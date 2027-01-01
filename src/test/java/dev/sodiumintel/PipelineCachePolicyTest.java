package dev.sodiumintel;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PipelineCachePolicyTest {
    private static final byte[] UUID_A = {
            0x10, 0x22, 0x34, 0x46, 0x58, 0x6A, 0x7C, (byte) 0x8E,
            (byte) 0x91, (byte) 0xA3, (byte) 0xB5, (byte) 0xC7, (byte) 0xD9, (byte) 0xEB, (byte) 0xFD, 0x0F
    };
    private static final byte[] UUID_B = {
            0x10, 0x22, 0x34, 0x46, 0x58, 0x6A, 0x7C, (byte) 0x8E,
            (byte) 0x91, (byte) 0xA3, (byte) 0xB5, (byte) 0xC7, (byte) 0xD9, (byte) 0xEB, (byte) 0xFD, 0x10
    };

    private static PipelineCachePolicy.CacheKey intelUhd620Key() {
        return new PipelineCachePolicy.CacheKey(0x8086, 0x5917, 0x0019085D, UUID_A);
    }

    @Test
    void roundTripsValidIntelCacheAtomicallyWithoutTempLeftovers(@TempDir Path tempDir) throws IOException {
        PipelineCachePolicy.CacheKey key = intelUhd620Key();
        assertTrue(key.isIntel());
        assertEquals("pipeline-cache-8086-5917.bin", key.cacheFileName());

        Path cacheFile = tempDir.resolve("nested").resolve(key.cacheFileName());
        byte[] payloadV1 = PipelineCachePolicy.createSyntheticVulkanPayload(key, new byte[]{1, 2, 3, 4, 5, 6, 7, 8});
        byte[] payloadV2 = PipelineCachePolicy.createSyntheticVulkanPayload(key, new byte[]{9, 10, 11, 12, 13, 14, 15, 16, 17});

        assertTrue(PipelineCachePolicy.writeAtomic(cacheFile, key, payloadV1));
        Optional<byte[]> readV1 = PipelineCachePolicy.readValidated(cacheFile, key);
        assertTrue(readV1.isPresent());
        assertArrayEquals(payloadV1, readV1.get());

        // Atomic overwrite replaces the previous cache and leaves no .tmp artifacts.
        assertTrue(PipelineCachePolicy.writeAtomic(cacheFile, key, payloadV2));
        Optional<byte[]> readV2 = PipelineCachePolicy.readValidated(cacheFile, key);
        assertTrue(readV2.isPresent());
        assertArrayEquals(payloadV2, readV2.get());

        try (var stream = Files.list(cacheFile.getParent())) {
            List<String> files = stream.map(p -> p.getFileName().toString()).toList();
            assertEquals(List.of("pipeline-cache-8086-5917.bin"), files);
        }
    }

    @Test
    void rejectsMismatchedVendorDeviceDriverOrUuid(@TempDir Path tempDir) {
        PipelineCachePolicy.CacheKey key = intelUhd620Key();
        Path cacheFile = tempDir.resolve(key.cacheFileName());
        byte[] payload = PipelineCachePolicy.createSyntheticVulkanPayload(key, new byte[]{42, 43, 44, 45});
        assertTrue(PipelineCachePolicy.writeAtomic(cacheFile, key, payload));

        PipelineCachePolicy.CacheKey wrongVendor = new PipelineCachePolicy.CacheKey(0x10DE, 0x5917, 0x0019085D, UUID_A);
        PipelineCachePolicy.CacheKey wrongDevice = new PipelineCachePolicy.CacheKey(0x8086, 0x56A0, 0x0019085D, UUID_A);
        PipelineCachePolicy.CacheKey wrongDriver = new PipelineCachePolicy.CacheKey(0x8086, 0x5917, 0x0019085E, UUID_A);
        PipelineCachePolicy.CacheKey wrongUuid = new PipelineCachePolicy.CacheKey(0x8086, 0x5917, 0x0019085D, UUID_B);

        assertFalse(wrongVendor.isIntel());
        assertTrue(PipelineCachePolicy.readValidated(cacheFile, wrongVendor).isEmpty());
        assertTrue(PipelineCachePolicy.readValidated(cacheFile, wrongDevice).isEmpty());
        assertTrue(PipelineCachePolicy.readValidated(cacheFile, wrongDriver).isEmpty());
        assertTrue(PipelineCachePolicy.readValidated(cacheFile, wrongUuid).isEmpty());
    }

    @Test
    void rejectsCorruptedBitFlipTruncationTrailingBytesAndMissingFiles(@TempDir Path tempDir) throws IOException {
        PipelineCachePolicy.CacheKey key = intelUhd620Key();
        Path missing = tempDir.resolve("does-not-exist.bin");
        assertTrue(PipelineCachePolicy.readValidated(missing, key).isEmpty());
        assertTrue(PipelineCachePolicy.readValidated(tempDir, key).isEmpty());

        byte[] payload = PipelineCachePolicy.createSyntheticVulkanPayload(key, new byte[]{1, 2, 3, 4, 5, 6, 7, 8});
        byte[] encoded = PipelineCachePolicy.encode(key, payload);
        assertTrue(PipelineCachePolicy.decodeAndValidate(encoded, key).isPresent());

        // Single-bit flip in payload fails SHA-256 integrity check.
        byte[] flippedPayload = encoded.clone();
        flippedPayload[flippedPayload.length - 1] ^= 0x01;
        assertTrue(PipelineCachePolicy.decodeAndValidate(flippedPayload, key).isEmpty());

        // Single-bit flip in magic fails header check.
        byte[] flippedMagic = encoded.clone();
        flippedMagic[0] ^= 0x01;
        assertTrue(PipelineCachePolicy.decodeAndValidate(flippedMagic, key).isEmpty());

        // Single-bit flip in envelope version fails.
        byte[] flippedVersion = encoded.clone();
        flippedVersion[4] ^= 0x02;
        assertTrue(PipelineCachePolicy.decodeAndValidate(flippedVersion, key).isEmpty());

        // Truncated file fails silently.
        byte[] truncated = new byte[encoded.length - 1];
        System.arraycopy(encoded, 0, truncated, 0, truncated.length);
        Path corruptFile = tempDir.resolve("corrupt.bin");
        Files.write(corruptFile, truncated);
        assertTrue(PipelineCachePolicy.readValidated(corruptFile, key).isEmpty());

        // Trailing garbage fails exact payloadLength check.
        byte[] trailing = new byte[encoded.length + 1];
        System.arraycopy(encoded, 0, trailing, 0, encoded.length);
        Files.write(corruptFile, trailing);
        assertTrue(PipelineCachePolicy.readValidated(corruptFile, key).isEmpty());

        // Garbage small file fails silently.
        Files.write(corruptFile, new byte[]{1, 2, 3});
        assertTrue(PipelineCachePolicy.readValidated(corruptFile, key).isEmpty());
    }

    @Test
    void rejectsInvalidVulkanPipelineCacheHeaderAndPreservesExistingFile(@TempDir Path tempDir) {
        PipelineCachePolicy.CacheKey key = intelUhd620Key();
        Path cacheFile = tempDir.resolve(key.cacheFileName());
        byte[] valid = PipelineCachePolicy.createSyntheticVulkanPayload(key, new byte[]{7, 8, 9});
        assertTrue(PipelineCachePolicy.writeAtomic(cacheFile, key, valid));

        // Bad headerSize (< 32)
        byte[] badHeaderSize = valid.clone();
        ByteBuffer.wrap(badHeaderSize).order(ByteOrder.LITTLE_ENDIAN).putInt(0, 16);
        assertFalse(PipelineCachePolicy.isValidVulkanHeader(badHeaderSize, key));
        assertFalse(PipelineCachePolicy.writeAtomic(cacheFile, key, badHeaderSize));

        // Version 1 must have exactly 32 header bytes, even when 33 would fit in the payload.
        byte[] extended = valid.clone();
        ByteBuffer.wrap(extended).order(ByteOrder.LITTLE_ENDIAN).putInt(0, 33);
        assertFalse(PipelineCachePolicy.writeAtomic(cacheFile, key, extended));

        // Bad headerSize (> payload.length)
        byte[] hugeHeaderSize = valid.clone();
        ByteBuffer.wrap(hugeHeaderSize).order(ByteOrder.LITTLE_ENDIAN).putInt(0, 999);
        assertFalse(PipelineCachePolicy.isValidVulkanHeader(hugeHeaderSize, key));
        assertFalse(PipelineCachePolicy.writeAtomic(cacheFile, key, hugeHeaderSize));

        // Bad headerVersion (!= 1)
        byte[] badHeaderVersion = valid.clone();
        ByteBuffer.wrap(badHeaderVersion).order(ByteOrder.LITTLE_ENDIAN).putInt(4, 2);
        assertFalse(PipelineCachePolicy.isValidVulkanHeader(badHeaderVersion, key));
        assertFalse(PipelineCachePolicy.writeAtomic(cacheFile, key, badHeaderVersion));

        // Bad inner UUID
        byte[] badInnerUuid = valid.clone();
        badInnerUuid[31] ^= 0xFF;
        assertFalse(PipelineCachePolicy.isValidVulkanHeader(badInnerUuid, key));
        assertFalse(PipelineCachePolicy.writeAtomic(cacheFile, key, badInnerUuid));

        // Existing valid file must remain untouched after rejected writes.
        Optional<byte[]> stillValid = PipelineCachePolicy.readValidated(cacheFile, key);
        assertTrue(stillValid.isPresent());
        assertArrayEquals(valid, stillValid.get());
    }

    @Test
    void rejectsWrongUuidLengthOnKeyConstruction() {
        assertThrows(IllegalArgumentException.class,
                () -> new PipelineCachePolicy.CacheKey(0x8086, 0x5917, 1, new byte[8]));
    }
}
