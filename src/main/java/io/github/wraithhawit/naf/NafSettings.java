package io.github.wraithhawit.naf;

import java.util.Locale;

import net.minecraft.network.chat.Component;

final class NafSettings {
    private NafSettings() {
    }

    enum Scheduler {
        FAIR_SHARING, OLDEST_FIRST, SHORTEST_FIRST;

        Scheduler next() {
            return values()[(ordinal() + 1) % values().length];
        }

        static Scheduler load(int index) {
            return index >= 0 && index < values().length ? values()[index] : FAIR_SHARING;
        }

        Component label() {
            return Component.translatable("message.naf.scheduler." + name().toLowerCase(Locale.ROOT));
        }
    }

    enum Redstone {
        IGNORE, ACTIVE_WITH_SIGNAL, ACTIVE_WITHOUT_SIGNAL;

        boolean allowsWork(boolean hasSignal) {
            return switch (this) {
                case IGNORE -> true;
                case ACTIVE_WITH_SIGNAL -> hasSignal;
                case ACTIVE_WITHOUT_SIGNAL -> !hasSignal;
            };
        }

        Redstone next() {
            return values()[(ordinal() + 1) % values().length];
        }

        static Redstone load(int index) {
            return index >= 0 && index < values().length ? values()[index] : IGNORE;
        }

        Component label() {
            return Component.translatable("message.naf.redstone." + name().toLowerCase(Locale.ROOT));
        }
    }
}
