package dev.sodiumintel;

import java.util.Map;

/** Owned by one Iris ProgramSamplers object. Both references expire with its layout. */
public record RenderView(Map<?, ?> source, Map<?, ?> view) {}
