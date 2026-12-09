package com.supermartijn642.movingelevators.elevator;

import com.mojang.datafixers.util.Pair;
import com.supermartijn642.core.TextComponents;
import com.supermartijn642.movingelevators.MovingElevators;
import com.supermartijn642.movingelevators.MovingElevatorsConfig;
import com.supermartijn642.movingelevators.blocks.ControllerBlockEntity;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.Containers;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.PressurePlateBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Created 8/6/2021 by SuperMartijn642
 */
public class ElevatorCage {

    public static ElevatorCage createCageAndClear(Level level, BlockPos startPos, int xSize, int ySize, int zSize){
        if(!canCreateCage(level, startPos, xSize, ySize, zSize, null))
            return null;

        BlockState[][][] states = new BlockState[xSize][ySize][zSize];
        CompoundTag[][][] entities = new CompoundTag[xSize][ySize][zSize];
        CompoundTag[][][] clientEntities = new CompoundTag[xSize][ySize][zSize];
        Tag[][][] entityItemStacks = new CompoundTag[xSize][ySize][zSize];
        VoxelShape shape = Shapes.empty();

        RegistryOps<Tag> ops = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        for(int x = 0; x < xSize; x++){
            for(int y = 0; y < ySize; y++){
                for(int z = 0; z < zSize; z++){
                    BlockPos pos = startPos.offset(x, y, z);
                    if(canBlockBeIgnored(level, pos))
                        continue;
                    states[x][y][z] = level.getBlockState(pos);
                    VoxelShape blockShape = states[x][y][z].getCollisionShape(level, pos);
                    blockShape = blockShape.move(x, y, z);
                    shape = Shapes.joinUnoptimized(shape, blockShape, BooleanOp.OR);
                    BlockEntity entity = level.getBlockEntity(pos);
                    if(entity != null){
                        CompoundTag tag = entity.saveWithFullMetadata(level.registryAccess());
                        tag.putInt("x", x);
                        tag.putInt("y", y);
                        tag.putInt("z", z);
                        entities[x][y][z] = tag;
                        // Clients only need the update tag for rendering
                        CompoundTag clientTag = entity.getUpdateTag(level.registryAccess());
                        clientTag.putString("id", BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(entity.getType()).toString());
                        clientTag.putInt("x", x);
                        clientTag.putInt("y", y);
                        clientTag.putInt("z", z);
                        clientEntities[x][y][z] = clientTag;
                        // Create an item to drop in case the block can't be placed back
                        ItemStack stack = new ItemStack(states[x][y][z].getBlock());
                        try(ProblemReporter.ScopedCollector scopedCollector = new ProblemReporter.ScopedCollector(entity.problemPath(), MovingElevators.LOGGER)){
                            TagValueOutput entityItemData = TagValueOutput.createWithContext(scopedCollector, level.registryAccess());
                            entity.saveCustomOnly(entityItemData);
                            //noinspection deprecation
                            entity.removeComponentsFromTag(entityItemData);
                            BlockItem.setBlockEntityData(stack, entity.getType(), entityItemData);
                        }
                        stack.applyComponents(entity.collectComponents());
                        entityItemStacks[x][y][z] = ItemStack.CODEC.encodeStart(ops, stack).getOrThrow();
                        // Clearing the block skips the controller's removal from its group
                        if(!level.isClientSide() && entity instanceof ControllerBlockEntity)
                            ElevatorGroupCapability.get(level).remove((ControllerBlockEntity)entity);
                    }
                }
            }
        }

        for(int x = 0; x < xSize; x++){
            for(int y = 0; y < ySize; y++){
                for(int z = 0; z < zSize; z++){
                    BlockPos pos = startPos.offset(x, y, z);
                    if(states[x][y][z] == null)
                        continue;
                    level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_SKIP_ALL_SIDEEFFECTS);
                }
            }
        }

        if(level instanceof ServerLevel){
            for(int x = 0; x < xSize; x++){
                for(int y = 0; y < ySize; y++){
                    for(int z = 0; z < zSize; z++){
                        BlockPos pos = startPos.offset(x, y, z);
                        BlockState state = states[x][y][z];
                        if(states[x][y][z] == null)
                            continue;
                        BlockState newState = level.getBlockState(pos);
                        state.affectNeighborsAfterRemoval((ServerLevel)level, pos, false);
                        newState.onPlace(level, pos, state, false);
                        markAndNotify(level, pos, level.getChunkAt(pos), states[x][y][z], newState, 1 | 2, 512);
                    }
                }
            }
        }

        shape.optimize();

        return level.isClientSide() ?
            new ClientElevatorCage(xSize, ySize, zSize, states, entities, clientEntities, entityItemStacks, shape.toAabbs()) :
            new ElevatorCage(xSize, ySize, zSize, states, entities, clientEntities, entityItemStacks, shape.toAabbs());
    }

    public static boolean canCreateCage(Level level, BlockPos startPos, int xSize, int ySize, int zSize, Player requester){
        boolean hasBlocks = false;
        for(int x = 0; x < xSize; x++){
            for(int y = 0; y < ySize; y++){
                for(int z = 0; z < zSize; z++){
                    if(canBlockBeIgnored(level, startPos.offset(x, y, z)))
                        continue;
                    if(!canBlockBeInCage(level, startPos.offset(x, y, z))){
                        if(requester instanceof ServerPlayer){
                            Component block = TextComponents.block(level.getBlockState(startPos.offset(x, y, z)).getBlock()).color(ChatFormatting.GOLD).get();
                            Component position = TextComponents.string("(").color(ChatFormatting.GRAY)
                                .append(TextComponents.number(startPos.getX() + x).color(ChatFormatting.GOLD).get()).string(",").color(ChatFormatting.GRAY)
                                .append(TextComponents.number(startPos.getY() + y).color(ChatFormatting.GOLD).get()).string(",").color(ChatFormatting.GRAY)
                                .append(TextComponents.number(startPos.getZ() + z).color(ChatFormatting.GOLD).get()).string(")").color(ChatFormatting.GRAY).get();
                            requester.displayClientMessage(TextComponents.translation("movingelevators.elevator.invalid_block", block, position).color(ChatFormatting.GRAY).get(), false);
                        }
                        return false;
                    }
                    hasBlocks = true;
                }
            }
        }
        if(!hasBlocks && requester instanceof ServerPlayer)
            requester.displayClientMessage(TextComponents.translation("movingelevators.elevator.empty").color(ChatFormatting.GRAY).get(), false);
        return hasBlocks;
    }

    public static boolean canBlockBeIgnored(Level level, BlockPos pos){
        return level.isEmptyBlock(pos) || level.getBlockState(pos).is(Blocks.LIGHT);
    }

    public static boolean canBlockBeInCage(Level level, BlockPos pos){
        BlockState state = level.getBlockState(pos);
        return state.getFluidState().isEmpty() && (state.getDestroySpeed(level, pos) >= 0 || MovingElevatorsConfig.allowUnbreakableBlocks.get());
    }

    public final int xSize, ySize, zSize;
    public final BlockState[][][] blockStates;
    public final CompoundTag[][][] blockEntityData;
    public final CompoundTag[][][] clientBlockEntityData;
    public final Tag[][][] blockEntityStacks;
    public final VoxelShape shape;
    public final List<AABB> collisionBoxes;
    public final AABB bounds;

    public ElevatorCage(int xSize, int ySize, int zSize, BlockState[][][] states, CompoundTag[][][] blockEntityData, CompoundTag[][][] clientBlockEntityData, Tag[][][] blockEntityStacks, List<AABB> collisionBoxes){
        this.blockEntityData = blockEntityData;
        this.clientBlockEntityData = clientBlockEntityData;
        this.blockEntityStacks = blockEntityStacks;
        if(states.length != xSize || states[0].length != ySize || states[0][0].length != zSize)
            throw new IllegalArgumentException("Given size and block state array do not match!");
        this.xSize = xSize;
        this.ySize = ySize;
        this.zSize = zSize;
        this.blockStates = states;
        this.collisionBoxes = Collections.unmodifiableList(collisionBoxes);
        VoxelShape shape = Shapes.empty();
        double minX = 0, minY = 0, minZ = 0, maxX = 0, maxY = 0, maxZ = 0;
        for(AABB box : collisionBoxes){
            shape = Shapes.joinUnoptimized(shape, Shapes.create(box), BooleanOp.OR);
            minX = Math.min(minX, box.minX);
            minY = Math.min(minY, box.minY);
            minZ = Math.min(minZ, box.minZ);
            maxX = Math.max(maxX, box.maxX);
            maxY = Math.max(maxY, box.maxY);
            maxZ = Math.max(maxZ, box.maxZ);
        }
        this.shape = shape.optimize();
        this.bounds = new AABB(minX, minY, minZ, maxX, maxY, maxZ);
    }

    public void place(Level level, BlockPos startPos){
        RegistryOps<Tag> ops = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        BlockState[][][] oldStates = new BlockState[this.xSize][this.ySize][this.zSize];
        for(int x = 0; x < this.xSize; x++){
            for(int y = 0; y < this.ySize; y++){
                for(int z = 0; z < this.zSize; z++){
                    BlockState state = this.blockStates[x][y][z];
                    BlockPos pos = startPos.offset(x, y, z);
                    BlockState currentState = level.getBlockState(pos);
                    if(state == null){
                        // Clear replaceable blocks, such as water and grass, from the cage's empty space
                        if(!canBlockBeIgnored(level, pos) && currentState.canBeReplaced() && !currentState.hasBlockEntity()){
                            level.destroyBlock(pos, true);
                            level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                        }
                        continue;
                    }
                    if(canBlockBeIgnored(level, pos) || currentState.getDestroySpeed(level, pos) >= 0){
                        oldStates[x][y][z] = currentState;
                        if(!level.isEmptyBlock(pos))
                            level.destroyBlock(pos, true);
                        level.setBlock(pos, state, Block.UPDATE_SKIP_ALL_SIDEEFFECTS);
                        if(this.blockEntityData[x][y][z] != null){
                            BlockEntity entity = BlockEntity.loadStatic(pos, state, this.blockEntityData[x][y][z], level.registryAccess());
                            if(entity != null)
                                level.setBlockEntity(entity);
                        }
                    }else{
                        Tag itemTag = this.blockEntityStacks[x][y][z];
                        ItemStack stack = itemTag == null ? new ItemStack(state.getBlock())
                            : ItemStack.CODEC.decode(ops, itemTag).result().map(Pair::getFirst).orElseGet(() -> new ItemStack(state.getBlock()));
                        Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, stack);
                    }
                }
            }
        }
        // Now update all block on the edges of the cage
        for(int x = 0; x < this.xSize; x++){
            for(int y = 0; y < this.ySize; y++){
                for(int z = 0; z < this.zSize; z++){
                    BlockState previousState = oldStates[x][y][z];
                    if(previousState == null)
                        continue;
                    BlockPos pos = startPos.offset(x, y, z);
                    BlockState state = level.getBlockState(pos);

                    // Update the block itself
                    state.onPlace(level, pos, previousState, true);

                    // Update neighboring blocks that are not part of the elevator cage
                    boolean isOnTheBoundary = x == 0 || x == this.xSize - 1
                        || y == 0 || y == this.ySize - 1
                        || z == 0 || z == this.zSize - 1;
                    int flags = isOnTheBoundary ? Block.UPDATE_ALL : Block.UPDATE_CLIENTS | Block.UPDATE_NONE | Block.UPDATE_KNOWN_SHAPE;
                    markAndNotify(level, pos, level.getChunkAt(pos), previousState, state, flags, 512);

                    // Special case for buttons and pressure plates to prevent them getting stuck
                    if(!level.isClientSide()
                        && state.getBlock() instanceof ButtonBlock
                        && state.hasProperty(ButtonBlock.POWERED)
                        && state.getValue(ButtonBlock.POWERED))
                        state.tick((ServerLevel)level, pos, level.random);
                    if(!level.isClientSide()
                        && state.getBlock() instanceof PressurePlateBlock
                        && state.hasProperty(PressurePlateBlock.POWERED)
                        && state.getValue(PressurePlateBlock.POWERED))
                        state.tick((ServerLevel)level, pos, level.random);

                    // Redstone wire only updates indirect neighbors when its power changes, not when it gets placed with a certain power
                    // Hence, special case for redstone wire
                    if(state.is(Blocks.REDSTONE_WIRE)){
                        boolean[] updateDirections = new boolean[6];
                        updateDirections[4] = x == 0;
                        updateDirections[5] = x == this.xSize - 1;
                        updateDirections[0] = y == 0;
                        updateDirections[1] = y == this.ySize - 1;
                        updateDirections[2] = z == 0;
                        updateDirections[3] = z == this.zSize - 1;
                        for(int i = 0; i < updateDirections.length; i++){
                            if(updateDirections[i]){
                                Direction direction = Direction.values()[i];
                                level.updateNeighborsAt(pos.relative(direction), Blocks.REDSTONE_WIRE);
                            }
                        }
                    }
                }
            }
        }
    }

    public List<ItemStack> getDrops(HolderLookup.Provider provider){
        RegistryOps<Tag> ops = provider.createSerializationContext(NbtOps.INSTANCE);
        List<ItemStack> drops = new ArrayList<>();
        for(int x = 0; x < this.xSize; x++){
            for(int y = 0; y < this.ySize; y++){
                for(int z = 0; z < this.zSize; z++){
                    if(this.blockStates[x][y][z] == null)
                        continue;
                    Optional<ItemStack> entityStack = Optional.ofNullable(this.blockEntityStacks[x][y][z])
                        .flatMap(t -> ItemStack.CODEC.decode(ops, t).result()).map(Pair::getFirst);
                    if(entityStack.isPresent())
                        drops.add(entityStack.get());
                    else
                        drops.add(new ItemStack(this.blockStates[x][y][z].getBlock()));
                }
            }
        }
        return drops;
    }

    public CompoundTag write(boolean forClient){
        CompoundTag compound = new CompoundTag();
        compound.putInt("xSize", this.xSize);
        compound.putInt("ySize", this.ySize);
        compound.putInt("zSize", this.zSize);
        ListTag palette = new ListTag();
        Map<BlockState,Integer> paletteIndices = new HashMap<>();
        int[] stateIndices = new int[this.xSize * this.ySize * this.zSize];
        ListTag entityData = new ListTag();
        for(int x = 0; x < this.xSize; x++){
            for(int y = 0; y < this.ySize; y++){
                for(int z = 0; z < this.zSize; z++){
                    int index = x * this.ySize * this.zSize + y * this.zSize + z;
                    BlockState state = this.blockStates[x][y][z];
                    if(state == null || state.getBlock() == Blocks.AIR)
                        state = Blocks.AIR.defaultBlockState();
                    if(!paletteIndices.containsKey(state)){
                        paletteIndices.put(state, palette.size());
                        palette.add(NbtUtils.writeBlockState(state));
                    }
                    stateIndices[index] = paletteIndices.get(state);
                    if(this.blockEntityData[x][y][z] != null){
                        CompoundTag tag = new CompoundTag();
                        tag.putInt("x", x);
                        tag.putInt("y", y);
                        tag.putInt("z", z);
                        if(forClient)
                            tag.put("data", this.clientBlockEntityData[x][y][z]);
                        else{
                            tag.put("data", this.blockEntityData[x][y][z]);
                            tag.put("clientData", this.clientBlockEntityData[x][y][z]);
                            tag.put("stack", this.blockEntityStacks[x][y][z]);
                        }
                        entityData.add(tag);
                    }
                }
            }
        }
        compound.put("blockStatePalette", palette);
        compound.putIntArray("blockStateIndices", stateIndices);
        compound.put("entityData", entityData);
        ListTag collisionBoxList = new ListTag();
        this.collisionBoxes.forEach(box -> collisionBoxList.add(writeBox(box)));
        compound.put("collisionBoxes", collisionBoxList);
        return compound;
    }

    public static ElevatorCage read(CompoundTag compound, boolean isClientSide){
        int xSize = compound.getIntOr("xSize", 0);
        int ySize = compound.getIntOr("ySize", 0);
        int zSize = compound.getIntOr("zSize", 0);
        // Older versions stored numeric block state ids rather than a palette
        boolean hasPalette = compound.contains("blockStatePalette");
        ListTag paletteTag = compound.getListOrEmpty("blockStatePalette");
        BlockState[] palette = new BlockState[paletteTag.size()];
        for(int i = 0; i < palette.length; i++)
            palette[i] = NbtUtils.readBlockState(BuiltInRegistries.BLOCK, paletteTag.getCompoundOrEmpty(i));
        int[] stateIds = compound.getIntArray(hasPalette ? "blockStateIndices" : "blockStates").orElseGet(() -> new int[0]);
        BlockState[][][] blockStates = new BlockState[xSize][ySize][zSize];
        for(int x = 0; x < xSize; x++){
            for(int y = 0; y < ySize; y++){
                for(int z = 0; z < zSize; z++){
                    int index = x * ySize * zSize + y * zSize + z;
                    BlockState state;
                    if(hasPalette)
                        state = stateIds[index] >= 0 && stateIds[index] < palette.length ? palette[stateIds[index]] : Blocks.AIR.defaultBlockState();
                    else
                        state = Block.stateById(stateIds[index]);
                    blockStates[x][y][z] = state.getBlock() == Blocks.AIR ? null : state;
                }
            }
        }
        CompoundTag[][][] entityTags = new CompoundTag[xSize][ySize][zSize];
        CompoundTag[][][] clientEntityTags = new CompoundTag[xSize][ySize][zSize];
        CompoundTag[][][] stackTags = new CompoundTag[xSize][ySize][zSize];
        ListTag entityData = compound.getListOrEmpty("entityData");
        for(Tag tag : entityData){
            int x = ((CompoundTag)tag).getIntOr("x", 0);
            int y = ((CompoundTag)tag).getIntOr("y", 0);
            int z = ((CompoundTag)tag).getIntOr("z", 0);
            entityTags[x][y][z] = ((CompoundTag)tag).getCompoundOrEmpty("data");
            // Older versions only stored the full data
            clientEntityTags[x][y][z] = ((CompoundTag)tag).getCompound("clientData").orElse(entityTags[x][y][z]);
            stackTags[x][y][z] = ((CompoundTag)tag).getCompoundOrEmpty("stack");
        }
        ListTag collisionBoxList = compound.getListOrEmpty("collisionBoxes");
        List<AABB> collisionBoxes = collisionBoxList.stream()
            .map(CompoundTag.class::cast)
            .map(ElevatorCage::readBox)
            .collect(Collectors.toList());
        return isClientSide ?
            new ClientElevatorCage(xSize, ySize, zSize, blockStates, entityTags, clientEntityTags, stackTags, collisionBoxes) :
            new ElevatorCage(xSize, ySize, zSize, blockStates, entityTags, clientEntityTags, stackTags, collisionBoxes);
    }

    private static CompoundTag writeBox(AABB box){
        CompoundTag compound = new CompoundTag();
        compound.putDouble("x1", box.minX);
        compound.putDouble("y1", box.minY);
        compound.putDouble("z1", box.minZ);
        compound.putDouble("x2", box.maxX);
        compound.putDouble("y2", box.maxY);
        compound.putDouble("z2", box.maxZ);
        return compound;
    }

    private static AABB readBox(CompoundTag compound){
        return new AABB(
            compound.getDoubleOr("x1", 0),
            compound.getDoubleOr("y1", 0),
            compound.getDoubleOr("z1", 0),
            compound.getDoubleOr("x2", 1),
            compound.getDoubleOr("y2", 1),
            compound.getDoubleOr("z2", 1)
        );
    }

    private static void markAndNotify(Level level, BlockPos pos, LevelChunk levelChunk, BlockState oldState, BlockState newState, int flags, int maxUpdates){
        BlockState currentState = level.getBlockState(pos);
        if(currentState == newState){
            if(oldState != currentState)
                level.setBlocksDirty(pos, oldState, currentState);

            if((flags & 2) != 0 && (!level.isClientSide() || (flags & 4) == 0) && (level.isClientSide() || levelChunk.getFullStatus() != null && levelChunk.getFullStatus().isOrAfter(FullChunkStatus.BLOCK_TICKING)))
                level.sendBlockUpdated(pos, oldState, newState, flags);

            if((flags & 1) != 0){
                level.updateNeighborsAt(pos, oldState.getBlock());
                if(!level.isClientSide() && newState.hasAnalogOutputSignal())
                    level.updateNeighbourForOutputSignal(pos, newState.getBlock());
            }

            if((flags & 16) == 0 && maxUpdates > 0){
                int k = flags & 0xFFFFFFDE;
                oldState.updateIndirectNeighbourShapes(level, pos, k, maxUpdates - 1);
                newState.updateNeighbourShapes(level, pos, k, maxUpdates - 1);
                newState.updateIndirectNeighbourShapes(level, pos, k, maxUpdates - 1);
            }
            level.updatePOIOnBlockStateChange(pos, oldState, currentState);
        }
    }
}
