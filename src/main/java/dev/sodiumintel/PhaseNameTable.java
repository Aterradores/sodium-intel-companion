package dev.sodiumintel;

/** Fixed size, confined to the owning pipeline's render thread. */
public final class PhaseNameTable {
    private record Pair(String input, String result) {
        private static String lookup(Pair pair, String s) {
            return pair != null && pair.input.equals(s) ? pair.result : null;
        }
    }
    private final Pair[] lower;
    private final Pair[] title;

    public PhaseNameTable(int size) {
        lower = new Pair[size];
        title = new Pair[size];
    }

    public String lower(int phase, String input) {
        return Pair.lookup(lower[phase], input);
    }
    public String title(int phase, String input) {
        return Pair.lookup(title[phase], input);
    }
    public String rememberLower(int phase, String input, String result) {
        lower[phase] = new Pair(input, result);
        return result;
    }
    public String rememberTitle(int phase, String input, String result) {
        title[phase] = new Pair(input, result);
        return result;
    }
}
