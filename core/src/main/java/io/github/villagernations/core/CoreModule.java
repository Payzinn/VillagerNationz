package io.github.villagernations.core;

/** Identifies the core code loaded by the runtime. */
public final class CoreModule {
    private CoreModule() {}

    public static String packageName() {
        return CoreModule.class.getPackageName();
    }
}
