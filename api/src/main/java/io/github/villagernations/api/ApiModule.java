package io.github.villagernations.api;

/** Identifies the API code loaded by the runtime. */
public final class ApiModule {
    private ApiModule() {}

    public static String packageName() {
        return ApiModule.class.getPackageName();
    }
}
