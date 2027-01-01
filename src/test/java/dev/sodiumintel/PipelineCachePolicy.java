package dev.sodiumintel;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Test-only legacy format. No part of this file is included in the release JAR.
 * Binary envelope, Vulkan header validation, and atomic disk persistence for
 * Intel Vulkan {@code VkPipelineCache} blobs. Pure Java for full unit testing.
 */
public final class PipelineCachePolicy {
    public static final int INTEL_VENDOR_ID = 0x8086;
    public static final int UUID_BYTES = 16;
    public static final int VK_PIPELINE_CACHE_HEADER_VERSION_ONE = 1;
    public static final int VK_HEADER_MIN_BYTES = 32;
    public static final int ENVELOPE_HEADER_BYTES = 72;
    public static final int MAX_PAYLOAD_BYTES = 64 * 1024 * 1024;

    private static final int MAGIC = 0x43504953; // "SIPC" little-endian
    private static final int FORMAT_VERSION = 1;
    private static final int SHA256_BYTES = 32;

    private PipelineCachePolicy() {
    }

    public static final class CacheKey {
        private final int vendorId;
        private final int deviceId;
        private final int driverVersion;
        private final byte[] pipelineCacheUuid;

        public CacheKey(int vendorId, int deviceId, int driverVersion, byte[] pipelineCacheUuid) {
            Objects.requireNonNull(pipelineCacheUuid, "pipelineCacheUuid");
            if (pipelineCacheUuid.length != UUID_BYTES) {
                throw new IllegalArgumentException("Expected " + UUID_BYTES + "-byte pipelineCacheUUID, got " + pipelineCacheUuid.length);
            }
            this.vendorId = vendorId;
            this.deviceId = deviceId;
            this.driverVersion = driverVersion;
            this.pipelineCacheUuid = Arrays.copyOf(pipelineCacheUuid, UUID_BYTES);
        }

        public int vendorId() {
            return vendorId;
        }

        public int deviceId() {
            return deviceId;
        }

        public int driverVersion() {
            return driverVersion;
        }

        public byte[] pipelineCacheUuid() {
            return Arrays.copyOf(pipelineCacheUuid, UUID_BYTES);
        }

        public boolean isIntel() {
            return vendorId == INTEL_VENDOR_ID;
        }

        public String cacheFileName() {
            return String.format(Locale.ROOT, "pipeline-cache-%04x-%04x.bin", vendorId & 0xFFFF, deviceId & 0xFFFF);
        }

        public String uuidHex() {
            return HexFormat.of().formatHex(pipelineCacheUuid);
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof CacheKey that)) return false;
            return vendorId == that.vendorId
                    && deviceId == that.deviceId
                    && driverVersion == that.driverVersion
                    && Arrays.equals(pipelineCacheUuid, that.pipelineCacheUuid);
        }

        @Override
        public int hashCode() {
            int result = Integer.hashCode(vendorId);
            result = 31 * result + Integer.hashCode(deviceId);
            result = 31 * result + Integer.hashCode(driverVersion);
            result = 31 * result + Arrays.hashCode(pipelineCacheUuid);
            return result;
        }

        @Override
        public String toString() {
            return String.format(Locale.ROOT, "vendor=0x%04x device=0x%04x driver=0x%08x uuid=%s",
                    vendorId, deviceId, driverVersion, uuidHex());
        }
    }

    /**
     * Validates a raw Vulkan {@code VkPipelineCacheHeaderVersionOne} header against
     * the active physical device identity (Vulkan Spec §10.6).
     */
    public static boolean isValidVulkanHeader(byte[] payload, CacheKey expected) {
        if (payload == null || expected == null) return false;
        if (payload.length < VK_HEADER_MIN_BYTES || payload.length > MAX_PAYLOAD_BYTES) return false;
        ByteBuffer view = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN);
        int headerSize = view.getInt(0);
        int headerVersion = view.getInt(4);
        int vendorId = view.getInt(8);
        int deviceId = view.getInt(12);
        if (headerSize != VK_HEADER_MIN_BYTES) return false;
        if (headerVersion != VK_PIPELINE_CACHE_HEADER_VERSION_ONE) return false;
        if (vendorId != expected.vendorId || deviceId != expected.deviceId) return false;
        return Arrays.equals(payload, 16, 16 + UUID_BYTES, expected.pipelineCacheUuid, 0, UUID_BYTES);
    }

    public static byte[] encode(CacheKey key, byte[] payload) {
        Objects.requireNonNull(key, "key");
        if (!isValidVulkanHeader(payload, key)) {
            throw new IllegalArgumentException("Payload failed Vulkan VkPipelineCache header validation for " + key);
        }
        byte[] digest = sha256(payload);
        byte[] out = new byte[ENVELOPE_HEADER_BYTES + payload.length];
        ByteBuffer buffer = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN);
        buffer.putInt(MAGIC);
        buffer.putInt(FORMAT_VERSION);
        buffer.putInt(key.vendorId);
        buffer.putInt(key.deviceId);
        buffer.putInt(key.driverVersion);
        buffer.put(key.pipelineCacheUuid);
        buffer.putInt(payload.length);
        buffer.put(digest);
        buffer.put(payload);
        return out;
    }

    public static Optional<byte[]> decodeAndValidate(byte[] encoded, CacheKey expected) {
        if (encoded == null || expected == null) return Optional.empty();
        if (encoded.length < ENVELOPE_HEADER_BYTES + VK_HEADER_MIN_BYTES
                || encoded.length > ENVELOPE_HEADER_BYTES + MAX_PAYLOAD_BYTES) {
            return Optional.empty();
        }
        ByteBuffer buffer = ByteBuffer.wrap(encoded).order(ByteOrder.LITTLE_ENDIAN);
        if (buffer.getInt() != MAGIC) return Optional.empty();
        if (buffer.getInt() != FORMAT_VERSION) return Optional.empty();
        if (buffer.getInt() != expected.vendorId) return Optional.empty();
        if (buffer.getInt() != expected.deviceId) return Optional.empty();
        if (buffer.getInt() != expected.driverVersion) return Optional.empty();
        byte[] storedUuid = new byte[UUID_BYTES];
        buffer.get(storedUuid);
        if (!Arrays.equals(storedUuid, expected.pipelineCacheUuid)) return Optional.empty();
        int payloadLength = buffer.getInt();
        if (payloadLength < VK_HEADER_MIN_BYTES
                || payloadLength > MAX_PAYLOAD_BYTES
                || payloadLength != encoded.length - ENVELOPE_HEADER_BYTES) {
            return Optional.empty();
        }
        byte[] expectedDigest = new byte[SHA256_BYTES];
        buffer.get(expectedDigest);
        byte[] payload = new byte[payloadLength];
        buffer.get(payload);
        if (!MessageDigest.isEqual(expectedDigest, sha256(payload))) return Optional.empty();
        if (!isValidVulkanHeader(payload, expected)) return Optional.empty();
        return Optional.of(payload);
    }

    public static Optional<byte[]> readValidated(Path targetFile, CacheKey expected) {
        if (targetFile == null || expected == null) return Optional.empty();
        try (FileChannel channel = FileChannel.open(targetFile, StandardOpenOption.READ)) {
            long size = channel.size();
            if (size < ENVELOPE_HEADER_BYTES + VK_HEADER_MIN_BYTES
                    || size > ENVELOPE_HEADER_BYTES + MAX_PAYLOAD_BYTES) {
                return Optional.empty();
            }
            ByteBuffer input = ByteBuffer.allocate((int) size);
            while (input.hasRemaining()) {
                if (channel.read(input) <= 0) return Optional.empty();
            }
            if (channel.size() != size) return Optional.empty();
            return decodeAndValidate(input.array(), expected);
        } catch (IOException | SecurityException ignored) {
            return Optional.empty();
        }
    }

    public static boolean writeAtomic(Path targetFile, CacheKey key, byte[] payload) {
        if (targetFile == null || key == null || !isValidVulkanHeader(payload, key)) return false;
        byte[] encoded = encode(key, payload);
        Path parent = targetFile.toAbsolutePath().getParent();
        if (parent == null) return false;
        Path tempFile = null;
        try {
            Files.createDirectories(parent);
            tempFile = Files.createTempFile(parent, targetFile.getFileName().toString() + ".", ".tmp");
            Files.write(tempFile, encoded, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING);
            Files.move(tempFile, targetFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            tempFile = null;
            return true;
        } catch (IOException | SecurityException ignored) {
            return false;
        } finally {
            if (tempFile != null) {
                try {
                    Files.deleteIfExists(tempFile);
                } catch (IOException ignored) {
                }
            }
        }
    }

    static byte[] createSyntheticVulkanPayload(CacheKey key, byte[] body) {
        byte[] safeBody = body == null ? new byte[0] : body;
        byte[] payload = new byte[VK_HEADER_MIN_BYTES + safeBody.length];
        ByteBuffer buffer = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN);
        buffer.putInt(VK_HEADER_MIN_BYTES);
        buffer.putInt(VK_PIPELINE_CACHE_HEADER_VERSION_ONE);
        buffer.putInt(key.vendorId);
        buffer.putInt(key.deviceId);
        buffer.put(key.pipelineCacheUuid);
        buffer.put(safeBody);
        return payload;
    }

    private static byte[] sha256(byte[] payload) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(payload);
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
