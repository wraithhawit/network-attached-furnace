package io.github.wraithhawit.naf;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

public final class NafRs2TaskTracking {
    private static final ThreadLocal<UUID> CURRENT = new ThreadLocal<>();
    private static final SavedData.Factory<PendingCancellations> FACTORY =
            new SavedData.Factory<>(PendingCancellations::new, PendingCancellations::load);
    private static final String DATA_ID = "naf_rs2_cancellations";

    private NafRs2TaskTracking() {
    }

    static UUID currentTask() {
        return CURRENT.get();
    }

    public static UUID enterTask(UUID id) {
        UUID previous = CURRENT.get();
        CURRENT.set(id);
        return previous;
    }

    public static void leaveTask(UUID previous) {
        if (previous == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(previous);
        }
    }

    static void requestCancellation(MinecraftServer server, UUID id) {
        var pending = server.overworld().getDataStorage().computeIfAbsent(FACTORY, DATA_ID);
        if (pending.tasks.add(id)) {
            pending.setDirty();
        }
    }

    public static boolean shouldCancel(MinecraftServer server, UUID id) {
        var pending = server.overworld().getDataStorage().get(FACTORY, DATA_ID);
        return pending != null && pending.tasks.contains(id);
    }

    public static void finishCancellation(MinecraftServer server, UUID id) {
        var pending = server.overworld().getDataStorage().get(FACTORY, DATA_ID);
        if (pending != null && pending.tasks.remove(id)) {
            pending.setDirty();
        }
    }

    private static final class PendingCancellations extends SavedData {
        private final Set<UUID> tasks = new HashSet<>();

        static PendingCancellations load(CompoundTag tag, HolderLookup.Provider registries) {
            var pending = new PendingCancellations();
            for (Tag value : tag.getList("tasks", Tag.TAG_COMPOUND)) {
                var entry = (CompoundTag) value;
                if (entry.hasUUID("id")) {
                    pending.tasks.add(entry.getUUID("id"));
                }
            }
            return pending;
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            var entries = new ListTag();
            for (UUID id : tasks) {
                var entry = new CompoundTag();
                entry.putUUID("id", id);
                entries.add(entry);
            }
            tag.put("tasks", entries);
            return tag;
        }
    }
}
