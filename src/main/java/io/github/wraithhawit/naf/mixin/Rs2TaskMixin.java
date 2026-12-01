package io.github.wraithhawit.naf.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.refinedmods.refinedstorage.api.autocrafting.task.ExternalPatternSinkProvider;
import com.refinedmods.refinedstorage.api.autocrafting.task.StepBehavior;
import com.refinedmods.refinedstorage.api.autocrafting.task.TaskImpl;
import com.refinedmods.refinedstorage.api.autocrafting.task.TaskListener;
import com.refinedmods.refinedstorage.api.autocrafting.task.TaskState;
import com.refinedmods.refinedstorage.api.storage.root.RootStorage;
import io.github.wraithhawit.naf.NafRs2TaskTracking;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(value = TaskImpl.class, remap = false)
abstract class Rs2TaskMixin {
    @WrapMethod(method = "step", remap = false)
    private boolean naf$step(RootStorage storage, ExternalPatternSinkProvider sinks, StepBehavior behavior,
            TaskListener listener, Operation<Boolean> original) {
        var task = (TaskImpl) (Object) this;
        var id = task.getId().id();
        var server = ServerLifecycleHooks.getCurrentServer();
        boolean cancelling = server != null && NafRs2TaskTracking.shouldCancel(server, id);
        if (cancelling) {
            task.cancel();
        }
        var previous = NafRs2TaskTracking.enterTask(id);
        try {
            boolean changed = original.call(storage, sinks, behavior, listener);
            if (cancelling && task.getState() == TaskState.COMPLETED) {
                NafRs2TaskTracking.finishCancellation(server, id);
            }
            return changed || cancelling;
        } finally {
            NafRs2TaskTracking.leaveTask(previous);
        }
    }
}
