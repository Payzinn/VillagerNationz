package io.github.villagernations.core.application.policy;

import java.util.function.IntPredicate;

/** Independent scopes. Only settings consumed by the running diagnostics are defined. */
public sealed interface Settings {
    enum Scope { CLIENT, SERVER }
    Scope scope();

    record Client(boolean logDiagnostics) implements Settings {
        public static final Client DEFAULT = new Client(false);

        @Override
        public Scope scope() {
            return Scope.CLIENT;
        }
    }

    record Server(int diagnosticPermissionLevel) implements Settings {
        public static final int MIN_LEVEL = 2;
        public static final int MAX_LEVEL = 4;
        public static final Server DEFAULT = new Server(MIN_LEVEL);

        public Server {
            if (diagnosticPermissionLevel < MIN_LEVEL || diagnosticPermissionLevel > MAX_LEVEL) {
                throw new IllegalArgumentException("Invalid diagnostic permission level");
            }
        }

        @Override
        public Scope scope() {
            return Scope.SERVER;
        }

        public boolean allowsDiagnostics(IntPredicate hasPermission) {
            return hasPermission.test(diagnosticPermissionLevel);
        }
    }
}
