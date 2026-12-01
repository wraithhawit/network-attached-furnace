package io.github.wraithhawit.naf;

import java.lang.reflect.Method;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.mojang.logging.LogUtils;
import com.refinedmods.refinedstorage.api.autocrafting.Pattern;
import com.refinedmods.refinedstorage.api.autocrafting.PatternLayout;
import com.refinedmods.refinedstorage.api.autocrafting.PatternType;
import com.refinedmods.refinedstorage.api.autocrafting.task.ExternalPatternSinkKey;
import com.refinedmods.refinedstorage.api.autocrafting.task.Task;
import com.refinedmods.refinedstorage.api.autocrafting.task.TaskId;
import com.refinedmods.refinedstorage.api.autocrafting.task.TaskImpl;
import com.refinedmods.refinedstorage.api.autocrafting.task.TaskSnapshot;
import com.refinedmods.refinedstorage.api.core.Action;
import com.refinedmods.refinedstorage.api.network.autocrafting.ParentContainer;
import com.refinedmods.refinedstorage.api.network.autocrafting.AutocraftingNetworkComponent;
import com.refinedmods.refinedstorage.api.network.energy.EnergyNetworkComponent;
import com.refinedmods.refinedstorage.api.network.impl.node.AbstractNetworkNode;
import com.refinedmods.refinedstorage.api.network.impl.node.patternprovider.PatternProviderNetworkNode;
import com.refinedmods.refinedstorage.api.network.node.GraphNetworkComponent;
import com.refinedmods.refinedstorage.api.network.storage.StorageNetworkComponent;
import com.refinedmods.refinedstorage.api.resource.ResourceAmount;
import com.refinedmods.refinedstorage.api.storage.Actor;
import com.refinedmods.refinedstorage.common.api.RefinedStorageApi;
import com.refinedmods.refinedstorage.common.api.autocrafting.PatternProviderItem;
import com.refinedmods.refinedstorage.common.api.support.network.ConnectionSink;
import com.refinedmods.refinedstorage.common.api.support.network.ConnectionStrategy;
import com.refinedmods.refinedstorage.common.api.support.network.NetworkNodeContainerProvider;
import com.refinedmods.refinedstorage.common.autocrafting.autocrafter.InWorldExternalPatternSinkKey;
import com.refinedmods.refinedstorage.common.support.resource.ItemResource;
import com.refinedmods.refinedstorage.common.support.resource.ResourceCodecs;
import com.refinedmods.refinedstorage.neoforge.api.RefinedStorageNeoForgeApi;
import org.slf4j.Logger;

import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;

final class NafRs2 {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String TASK_CODEC_CLASS =
            "com.refinedmods.refinedstorage.common.autocrafting.autocrafter.TaskSnapshotPersistence";
    private final NafBlockEntity block;
    private final ProviderNode node = new ProviderNode();
    private final NetworkNodeContainerProvider provider;
    private final ListTag undecoded = new ListTag();
    private boolean initialized;
    private boolean recovered;

    NafRs2(NafBlockEntity block, ListTag savedTasks) {
        this.block = block;
        TaskCodec.verify();
        provider = RefinedStorageApi.INSTANCE.createNetworkNodeContainerProvider();
        provider.addContainer(RefinedStorageApi.INSTANCE.createNetworkNodeContainer(block, node)
                .name("Network Attached Furnace")
                .connectionStrategy(new ConnectionStrategy() {
                    @Override
                    public void addOutgoingConnections(ConnectionSink sink) {
                        for (Direction face : Direction.values()) {
                            sink.tryConnectInSameDimension(block.getBlockPos().relative(face), face.getOpposite());
                        }
                    }

                    @Override
                    public boolean canAcceptIncomingConnection(Direction direction, BlockState state) {
                        return true;
                    }
                }).build());
        for (Tag saved : savedTasks) {
            try {
                node.addTask(new TaskImpl(TaskCodec.decode((CompoundTag) saved)));
            } catch (RuntimeException ex) {
                undecoded.add(saved.copy());
                LOGGER.error("Could not restore RS2 NAF task at {}. Its snapshot was retained.", block.getBlockPos(), ex);
            }
        }
    }

    static void registerCapabilities(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(RefinedStorageNeoForgeApi.INSTANCE.getNetworkNodeContainerProviderCapability(),
                Naf.BLOCK_ENTITY.get(), (block, face) -> block.rs2().provider);
    }

    void initialize() {
        if (!initialized) {
            initialized = true;
            provider.initialize(block.getLevel(), null);
        }
    }

    void disconnect() {
        if (initialized) {
            provider.remove(block.getLevel());
            initialized = false;
        }
    }

    boolean hasNeighbor() {
        var level = block.getLevel();
        var capability = RefinedStorageNeoForgeApi.INSTANCE.getNetworkNodeContainerProviderCapability();
        for (Direction face : Direction.values()) {
            var pos = block.getBlockPos().relative(face);
            if (level.hasChunkAt(pos) && !(level.getBlockEntity(pos) instanceof NafBlockEntity)) {
                var neighbor = level.getCapability(capability, pos, face.getOpposite());
                if (neighbor != null && neighbor.getContainers().stream()
                        .anyMatch(container -> container.canAcceptIncomingConnection(face.getOpposite(), block.getBlockState()))) {
                    return true;
                }
            }
        }
        return false;
    }

    boolean powered() {
        return node.getNetwork() != null && node.getNetwork().getComponent(EnergyNetworkComponent.class)
                .getStored() >= node.getEnergyUsage();
    }

    void updateActiveness(boolean enabled) {
        boolean active = enabled && powered();
        if (active != node.isActive()) {
            node.setActive(active);
        }
    }

    boolean online() {
        return node.isActive() && node.getNetwork() != null;
    }

    Object patternIdentity(ItemStack stack) {
        Pattern pattern = decode(stack);
        return pattern == null ? null : pattern.layout();
    }

    boolean isPattern(ItemStack stack) {
        return decode(stack) != null;
    }

    private Pattern decode(ItemStack stack) {
        if (!(stack.getItem() instanceof PatternProviderItem item)) {
            return null;
        }
        var decoded = item.getPattern(stack, block.getLevel()).orElse(null);
        if (decoded == null || decoded.layout().type() != PatternType.EXTERNAL) {
            return null;
        }
        for (var ingredient : decoded.layout().ingredients()) {
            for (var input : ingredient.inputs()) {
                if (!(input instanceof ItemResource resource) || !block.hasSmeltingRecipe(resource.toItemStack())) {
                    return null;
                }
            }
        }
        return decoded;
    }

    NafBlockEntity.StockPattern stockPattern(ItemStack stack) {
        Pattern pattern = decode(stack);
        if (pattern == null || !(pattern.layout().outputs().getFirst().resource() instanceof ItemResource output)) {
            return null;
        }
        var ingredients = new LinkedHashMap<ItemResource, Long>();
        for (var ingredient : pattern.layout().ingredients()) {
            if (!(ingredient.inputs().getFirst() instanceof ItemResource item)) {
                return null;
            }
            if (ingredient.amount() > Integer.MAX_VALUE) {
                return null;
            }
            ingredients.merge(item, ingredient.amount(), Long::sum);
        }
        return new NafBlockEntity.StockPattern(pattern.layout(), output.toItemStack(), ingredients.entrySet().stream()
                .map(entry -> new NafBlockEntity.CountedInput(entry.getKey().toItemStack(), entry.getValue())).toList(),
                pattern.layout().ingredients().size() == 1);
    }

    void refresh(boolean advertise) {
        Set<Pattern> patterns = new LinkedHashSet<>();
        if (advertise) {
            for (int slot = 0; slot < block.patterns().getSlots(); slot++) {
                Pattern pattern = decode(block.patterns().getStackInSlot(slot));
                if (pattern != null) {
                    patterns.add(pattern);
                }
            }
        }
        node.setPatterns(patterns);
    }

    void tickTasks() {
        if (!node.getTasks().isEmpty()) {
            block.setChanged();
        }
        node.doWork();
    }

    void cancelTasks() {
        for (Task task : List.copyOf(node.getTasks())) {
            node.cancelTask(task.getId());
        }
    }

    boolean hasTasks() {
        return !node.getTasks().isEmpty();
    }

    boolean hasHeldWork() {
        return hasTasks() || !undecoded.isEmpty();
    }

    int heldTaskCount() {
        return node.getTasks().size() + undecoded.size();
    }

    void cancelDispatchedTasks(Set<UUID> tasks, boolean breaking) {
        var network = node.getNetwork();
        for (UUID id : tasks) {
            if (!breaking || node.getTasks().stream().noneMatch(task -> task.getId().id().equals(id))) {
                NafRs2TaskTracking.requestCancellation(block.getLevel().getServer(), id);
                if (network != null) {
                    network.getComponent(AutocraftingNetworkComponent.class).cancel(new TaskId(id));
                }
            }
        }
    }

    double draw(double requested) {
        var network = node.getNetwork();
        var energy = network.getComponent(EnergyNetworkComponent.class);
        long surplus = energy.getStored();
        // RS2 nodes charge in their own tick order. Leave a full tick of grid upkeep
        // even when this NAF runs before the terminal, drives or another NAF.
        for (var container : network.getComponent(GraphNetworkComponent.class).getContainers()) {
            if (container.getNode() instanceof AbstractNetworkNode consumer) {
                long idle = Math.max(0, consumer.getEnergyUsage());
                if (surplus <= idle) {
                    return 0;
                }
                surplus -= idle;
            }
        }
        return Math.min(requested, energy.extract(Math.min(surplus, (long) Math.ceil(requested))));
    }

    NafBlockEntity.StorageAccess storageAccess() {
        var storage = storage();
        return new NafBlockEntity.StorageAccess() {
            @Override
            public long count(ItemStack item) {
                return storage.get(ItemResource.ofItemStack(item));
            }

            @Override
            public long insert(ItemStack item, long amount) {
                return storage.insert(ItemResource.ofItemStack(item), amount, Action.EXECUTE, Actor.EMPTY);
            }

            @Override
            public long extract(ItemStack item, long amount, boolean simulate) {
                return storage.extract(ItemResource.ofItemStack(item), amount,
                        simulate ? Action.SIMULATE : Action.EXECUTE, Actor.EMPTY);
            }
        };
    }

    private StorageNetworkComponent storage() {
        return node.getNetwork().getComponent(StorageNetworkComponent.class);
    }

    ListTag saveTasks() {
        ListTag tasks = undecoded.copy();
        for (Task task : node.getTasks()) {
            tasks.add(TaskCodec.encode(((TaskImpl) task).createSnapshot()));
        }
        return tasks;
    }

    void recoverOnBreak() {
        if (recovered) {
            return;
        }
        recovered = true;
        cancelTasks();
        CompoundTag recovery = new CompoundTag();
        ListTag resources = new ListTag();
        StorageNetworkComponent storage = node.getNetwork() == null ? null : storage();
        for (Task task : node.getTasks()) {
            var held = ((TaskImpl) task).createSnapshot().copyInternalStorage();
            for (ResourceAmount entry : held.copyState()) {
                long left = entry.amount();
                if (storage != null) {
                    left -= storage.insert(entry.resource(), left, Action.EXECUTE, Actor.EMPTY);
                }
                if (left == 0) {
                    continue;
                }
                if (entry.resource() instanceof ItemResource item) {
                    drop(item.toItemStack(), left);
                } else {
                    resources.add(ResourceCodecs.AMOUNT_CODEC.encodeStart(NbtOps.INSTANCE,
                            new ResourceAmount(entry.resource(), left)).getOrThrow());
                }
            }
        }
        recovery.put("resources", resources);
        recovery.put("tasks", undecoded.copy());
        block.dropRecovery(recovery);
    }

    CompoundTag recoverCapsule(CompoundTag recovery) {
        ListTag remaining = new ListTag();
        for (Tag tag : recovery.getList("resources", Tag.TAG_COMPOUND)) {
            var amount = ResourceCodecs.AMOUNT_CODEC.parse(NbtOps.INSTANCE, tag).result().orElse(null);
            if (amount == null) {
                remaining.add(tag.copy());
                continue;
            }
            long left = amount.amount() - storage().insert(amount.resource(), amount.amount(), Action.EXECUTE, Actor.EMPTY);
            if (left > 0) {
                remaining.add(ResourceCodecs.AMOUNT_CODEC.encodeStart(NbtOps.INSTANCE,
                        new ResourceAmount(amount.resource(), left)).getOrThrow());
            }
        }
        ListTag tasks = new ListTag();
        Set<TaskId> existing = new HashSet<>();
        node.getTasks().forEach(task -> existing.add(task.getId()));
        for (Tag tag : recovery.getList("tasks", Tag.TAG_COMPOUND)) {
            try {
                var task = new TaskImpl(TaskCodec.decode((CompoundTag) tag));
                if (existing.add(task.getId())) {
                    task.cancel();
                    node.addTask(task);
                } else {
                    tasks.add(tag.copy());
                }
            } catch (RuntimeException ex) {
                tasks.add(tag.copy());
            }
        }
        CompoundTag result = new CompoundTag();
        result.put("resources", remaining);
        result.put("tasks", tasks);
        return result;
    }

    private void drop(ItemStack stack, long remaining) {
        while (remaining > 0) {
            int amount = (int) Math.min(remaining, stack.getMaxStackSize());
            block.dropItem(stack.copyWithCount(amount));
            remaining -= amount;
        }
    }

    private final class ProviderNode extends PatternProviderNetworkNode {
        private final Set<ParentContainer> parents = new HashSet<>();
        private Set<Pattern> patterns = Set.of();
        private Set<PatternLayout> layouts = Set.of();

        ProviderNode() {
            super(1, 0);
            setStepBehavior(this);
        }

        void setPatterns(Set<Pattern> newPatterns) {
            if (isActive()) {
                for (ParentContainer parent : parents) {
                    patterns.stream().filter(pattern -> !newPatterns.contains(pattern))
                            .forEach(pattern -> parent.remove(this, pattern));
                    newPatterns.stream().filter(pattern -> !patterns.contains(pattern))
                            .forEach(pattern -> parent.add(this, pattern, getPriority()));
                }
            }
            patterns = newPatterns;
            var newLayouts = new HashSet<PatternLayout>();
            newPatterns.forEach(pattern -> newLayouts.add(pattern.layout()));
            layouts = Set.copyOf(newLayouts);
        }

        @Override
        protected void onActiveChanged(boolean active) {
            super.onActiveChanged(active);
            for (ParentContainer parent : parents) {
                for (Pattern pattern : patterns) {
                    if (active) {
                        parent.add(this, pattern, getPriority());
                    } else {
                        parent.remove(this, pattern);
                    }
                }
            }
        }

        @Override
        public void onAddedIntoContainer(ParentContainer parent) {
            super.onAddedIntoContainer(parent);
            parents.add(parent);
            if (isActive()) {
                patterns.forEach(pattern -> parent.add(this, pattern, getPriority()));
            }
        }

        @Override
        public void onRemovedFromContainer(ParentContainer parent) {
            parents.remove(parent);
            if (isActive()) {
                patterns.forEach(pattern -> parent.remove(this, pattern));
            }
            super.onRemovedFromContainer(parent);
        }

        @Override
        public void addTask(Task task) {
            if (!(task instanceof TaskImpl)) {
                throw new IllegalArgumentException("Unsupported RS2 task " + task.getClass().getName());
            }
            super.addTask(task);
            block.setChanged();
        }

        @Override
        public void cancelTask(TaskId taskId) {
            super.cancelTask(taskId);
            block.setChanged();
        }

        @Override
        public ExternalPatternSinkKey getKey() {
            return new InWorldExternalPatternSinkKey("Network Attached Furnace", Naf.BLOCK.toStack());
        }

        @Override
        public int getSteps(Pattern pattern) {
            var network = getNetwork();
            if (network == null || pattern.layout().type() != PatternType.EXTERNAL) {
                return 1;
            }
            var sinks = network.getComponent(AutocraftingNetworkComponent.class)
                    .getSinksByPatternLayout(pattern.layout());
            long steps = 0;
            for (var sink : sinks) {
                if (sink instanceof ProviderNode provider) {
                    steps += provider.freeSteps(pattern.layout());
                } else {
                    steps++;
                }
            }
            // RS2 still needs to step a pattern to observe outputs and completion.
            return (int) Math.clamp(steps, 1, NafBlockEntity.MAX_ITERATION_INPUTS);
        }

        private int freeSteps(PatternLayout layout) {
            if (!layouts.contains(layout) || !isActive() || !block.canAccept(NafNetwork.RS2)) {
                return 0;
            }
            int shortest = Integer.MAX_VALUE;
            long inputs = 0;
            for (var ingredient : layout.ingredients()) {
                inputs += ingredient.amount();
                for (var resource : ingredient.inputs()) {
                    if (resource instanceof ItemResource item) {
                        shortest = Math.min(shortest, block.recipeTicks(item.toItemStack()));
                    }
                }
            }
            int free = block.freeAutocraftCapacity(NafNetwork.RS2, shortest);
            return inputs > 0 ? (int) Math.ceilDiv(free, inputs) : 0;
        }

        @Override
        public Result accept(Pattern pattern, Collection<ResourceAmount> resources, Action action) {
            if (!layouts.contains(pattern.layout()) || !block.canAccept(NafNetwork.RS2)) {
                return Result.REJECTED;
            }
            var inputs = resources.stream().map(entry -> entry.resource() instanceof ItemResource item
                    ? new NafBlockEntity.CountedInput(item.toItemStack(), entry.amount())
                    : new NafBlockEntity.CountedInput(ItemStack.EMPTY, entry.amount())).toList();
            return block.accept(NafNetwork.RS2, inputs, action == Action.EXECUTE, NafRs2TaskTracking.currentTask())
                    ? Result.ACCEPTED : Result.REJECTED;
        }
    }

    private static final class TaskCodec {
        private static final Method ENCODE = bind("encodeSnapshot", TaskSnapshot.class);
        private static final Method DECODE = bind("decodeSnapshot", CompoundTag.class);

        static void verify() {
        }

        static CompoundTag encode(TaskSnapshot snapshot) {
            return (CompoundTag) call(ENCODE, snapshot);
        }

        static TaskSnapshot decode(CompoundTag snapshot) {
            return (TaskSnapshot) call(DECODE, snapshot);
        }

        private static Method bind(String name, Class<?> arg) {
            try {
                var method = Class.forName(TASK_CODEC_CLASS).getDeclaredMethod(name, arg);
                method.setAccessible(true);
                return method;
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException("RS2 2.0.9 task persistence is unavailable", ex);
            }
        }

        private static Object call(Method method, Object argument) {
            try {
                return method.invoke(null, argument);
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException("RS2 2.0.9 could not process a NAF task snapshot", ex);
            }
        }
    }
}
