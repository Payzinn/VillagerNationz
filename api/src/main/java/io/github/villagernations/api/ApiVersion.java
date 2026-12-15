package io.github.villagernations.api;

/** Public contract version, independent of the mod and storage formats. */
public record ApiVersion(int major, int minor) {
    public static final ApiVersion CURRENT = new ApiVersion(0, 1);

    public ApiVersion {
        if (major < 0 || minor < 0) throw new IllegalArgumentException("Negative API version");
    }
}
