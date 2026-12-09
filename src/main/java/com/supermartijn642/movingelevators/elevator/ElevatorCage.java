package com.supermartijn642.movingelevators.elevator;

import com.supermartijn642.core.TextComponents;
import com.supermartijn642.movingelevators.MovingElevatorsConfig;
import com.supermartijn642.movingelevators.blocks.ControllerBlockEntity;
import com.supermartijn642.movingelevators.extensions.MovingElevatorsLevelChunk;
import net.minecraft.block.*;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.ServerPlayerEntity;
import net.minecraft.inventory.IClearable;
import net.minecraft.inventory.InventoryHelper;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompoundNBT;
import net.minecraft.nbt.INBT;
import net.minecraft.nbt.ListNBT;
import net.minecraft.nbt.NBTUtil;
import net.minecraft.nbt.StringNBT;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.Direction;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.shapes.IBooleanFunction;
import net.minecraft.util.math.shapes.VoxelShape;
import net.minecraft.util.math.shapes.VoxelShapes;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.server.ServerWorld;
import net.minecraftforge.common.util.Constants;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Created 8/6/2021 by SuperMartijn642
 */
public class ElevatorCage {

    public static ElevatorCage createCageAndClear(World level, BlockPos startPos, int xSize, int ySize, int zSize){
        if(!canCreateCage(level, startPos, xSize, ySize, zSize, null))
            return null;

        BlockState[][][] states = new BlockState[xSize][ySize][zSize];
        CompoundNBT[][][] entities = new CompoundNBT[xSize][ySize][zSize];
        CompoundNBT[][][] clientEntities = new CompoundNBT[xSize][ySize][zSize];
        CompoundNBT[][][] entityItemStacks = new CompoundNBT[xSize][ySize][zSize];
        VoxelShape shape = VoxelShapes.empty();

        for(int x = 0; x < xSize; x++){
            for(int y = 0; y < ySize; y++){
                for(int z = 0; z < zSize; z++){
                    BlockPos pos = startPos.offset(x, y, z);
                    if(canBlockBeIgnored(level, pos))
                        continue;
                    states[x][y][z] = level.getBlockState(pos);
                    VoxelShape blockShape = states[x][y][z].getCollisionShape(level, pos);
                    blockShape = blockShape.move(x, y, z);
                    shape = VoxelShapes.joinUnoptimized(shape, blockShape, IBooleanFunction.OR);
                    TileEntity entity = level.getBlockEntity(pos);
                    if(entity != null){
                        CompoundNBT tag = entity.save(new CompoundNBT());
                        tag.putInt("x", x);
                        tag.putInt("y", y);
                        tag.putInt("z", z);
                        entities[x][y][z] = tag;
                        // Clients only need the update tag for rendering
                        CompoundNBT clientTag = entity.getUpdateTag();
                        clientTag.putString("id", entity.getType().getRegistryName().toString());
                        clientTag.putInt("x", x);
                        clientTag.putInt("y", y);
                        clientTag.putInt("z", z);
                        clientEntities[x][y][z] = clientTag;
                        // Create an item to drop in case the block can't be placed back
                        ItemStack stack = new ItemStack(states[x][y][z].getBlock());
                        tag = tag.copy();
                        tag.remove("x");
                        tag.remove("y");
                        tag.remove("z");
                        stack.addTagElement("BlockEntityTag", tag);
                        CompoundNBT displayTag = new CompoundNBT();
                        ListNBT loreTag = new ListNBT();
                        loreTag.add(StringNBT.valueOf("\"(+NBT)\""));
                        displayTag.put("Lore", loreTag);
                        stack.addTagElement("display", displayTag);
                        entityItemStacks[x][y][z] = stack.serializeNBT();
                        // Clearing the block skips the controller's removal from its group
                        if(entity instanceof ControllerBlockEntity && ((ControllerBlockEntity)entity).hasGroup())
                            ((ControllerBlockEntity)entity).onRemove();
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
                    TileEntity entity = level.getBlockEntity(pos);
                    if(entity != null){
                        IClearable.tryClear(entity);
                        level.removeBlockEntity(pos);
                    }
                    // Suppress any block updates
                    Chunk chunk = level.getChunkAt(pos);
                    //noinspection ConstantValue
                    if(chunk != null){
                        ((MovingElevatorsLevelChunk)chunk).movingElevatorsSuppressBlockUpdates(true);
                        try{
                            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 4 | 16);
                        }finally{
                            ((MovingElevatorsLevelChunk)chunk).movingElevatorsSuppressBlockUpdates(false);
                        }
                    }else
                        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 4 | 16);
                }
            }
        }

        for(int x = 0; x < xSize; x++){
            for(int y = 0; y < ySize; y++){
                for(int z = 0; z < zSize; z++){
                    BlockPos pos = startPos.offset(x, y, z);
                    BlockState state = states[x][y][z];
                    if(states[x][y][z] == null)
                        continue;
                    BlockState newState = level.getBlockState(pos);
                    state.onRemove(level, pos, newState, false);
                    level.markAndNotifyBlock(pos, level.getChunkAt(pos), states[x][y][z], newState, 1 | 2, 512);
                }
            }
        }

        shape.optimize();

        return level.isClientSide ?
            new ClientElevatorCage(xSize, ySize, zSize, states, entities, clientEntities, entityItemStacks, shape.toAabbs()) :
            new ElevatorCage(xSize, ySize, zSize, states, entities, clientEntities, entityItemStacks, shape.toAabbs());
    }

    public static boolean canCreateCage(World level, BlockPos startPos, int xSize, int ySize, int zSize, PlayerEntity requester){
        boolean hasBlocks = false;
        for(int x = 0; x < xSize; x++){
            for(int y = 0; y < ySize; y++){
                for(int z = 0; z < zSize; z++){
                    if(canBlockBeIgnored(level, startPos.offset(x, y, z)))
                        continue;
                    if(!canBlockBeInCage(level, startPos.offset(x, y, z))){
                        if(requester instanceof ServerPlayerEntity){
                            ITextComponent block = TextComponents.block(level.getBlockState(startPos.offset(x, y, z)).getBlock()).color(TextFormatting.GOLD).get();
                            ITextComponent position = TextComponents.string("(").color(TextFormatting.GRAY)
                                .append(TextComponents.number(startPos.getX() + x).color(TextFormatting.GOLD).get()).string(",").color(TextFormatting.GRAY)
                                .append(TextComponents.number(startPos.getY() + y).color(TextFormatting.GOLD).get()).string(",").color(TextFormatting.GRAY)
                                .append(TextComponents.number(startPos.getZ() + z).color(TextFormatting.GOLD).get()).string(")").color(TextFormatting.GRAY).get();
                            requester.displayClientMessage(TextComponents.translation("movingelevators.elevator.invalid_block", block, position).color(TextFormatting.GRAY).get(), false);
                        }
                        return false;
                    }
                    hasBlocks = true;
                }
            }
        }
        if(!hasBlocks && requester instanceof ServerPlayerEntity)
            requester.displayClientMessage(TextComponents.translation("movingelevators.elevator.empty").color(TextFormatting.GRAY).get(), false);
        return hasBlocks;
    }

    public static boolean canBlockBeIgnored(World level, BlockPos pos){
        return level.isEmptyBlock(pos);
    }

    public static boolean canBlockBeInCage(World level, BlockPos pos){
        BlockState state = level.getBlockState(pos);
        return state.getFluidState().isEmpty() && (state.getDestroySpeed(level, pos) >= 0 || MovingElevatorsConfig.allowUnbreakableBlocks.get());
    }

    public final int xSize, ySize, zSize;
    public final BlockState[][][] blockStates;
    public final CompoundNBT[][][] blockEntityData;
    public final CompoundNBT[][][] clientBlockEntityData;
    public final CompoundNBT[][][] blockEntityStacks;
    public final VoxelShape shape;
    public final List<AxisAlignedBB> collisionBoxes;
    public final AxisAlignedBB bounds;

    public ElevatorCage(int xSize, int ySize, int zSize, BlockState[][][] states, CompoundNBT[][][] blockEntityData, CompoundNBT[][][] clientBlockEntityData, CompoundNBT[][][] blockEntityStacks, List<AxisAlignedBB> collisionBoxes){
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
        VoxelShape shape = VoxelShapes.empty();
        double minX = 0, minY = 0, minZ = 0, maxX = 0, maxY = 0, maxZ = 0;
        for(AxisAlignedBB box : collisionBoxes){
            shape = VoxelShapes.joinUnoptimized(shape, VoxelShapes.create(box), IBooleanFunction.OR);
            minX = Math.min(minX, box.minX);
            minY = Math.min(minY, box.minY);
            minZ = Math.min(minZ, box.minZ);
            maxX = Math.max(maxX, box.maxX);
            maxY = Math.max(maxY, box.maxY);
            maxZ = Math.max(maxZ, box.maxZ);
        }
        this.shape = shape.optimize();
        this.bounds = new AxisAlignedBB(minX, minY, minZ, maxX, maxY, maxZ);
    }

    public void place(World level, BlockPos startPos){
        BlockState[][][] oldStates = new BlockState[this.xSize][this.ySize][this.zSize];
        for(int x = 0; x < this.xSize; x++){
            for(int y = 0; y < this.ySize; y++){
                for(int z = 0; z < this.zSize; z++){
                    BlockState state = this.blockStates[x][y][z];
                    BlockPos pos = startPos.offset(x, y, z);
                    BlockState currentState = level.getBlockState(pos);
                    if(state == null){
                        // Clear replaceable blocks, such as water and grass, from the cage's empty space
                        if(!canBlockBeIgnored(level, pos) && currentState.getMaterial().isReplaceable() && !currentState.hasTileEntity()){
                            level.destroyBlock(pos, true);
                            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
                        }
                        continue;
                    }
                    if(canBlockBeIgnored(level, pos) || currentState.getDestroySpeed(level, pos) >= 0){
                        oldStates[x][y][z] = currentState;
                        if(!level.isEmptyBlock(pos))
                            level.destroyBlock(pos, true);
                        // Suppress any block updates
                        Chunk chunk = level.getChunkAt(pos);
                        //noinspection ConstantValue
                        if(chunk != null){
                            ((MovingElevatorsLevelChunk)chunk).movingElevatorsSuppressBlockUpdates(true);
                            try{
                                level.setBlock(pos, state, 4 | 16);
                            }finally{
                                ((MovingElevatorsLevelChunk)chunk).movingElevatorsSuppressBlockUpdates(false);
                            }
                        }else
                            level.setBlock(pos, state, 4 | 16);
                        if(this.blockEntityData[x][y][z] != null){
                            TileEntity entity = TileEntity.loadStatic(state, this.blockEntityData[x][y][z]);
                            if(entity != null)
                                level.setBlockEntity(pos, entity);
                        }
                    }else{
                        CompoundNBT itemTag = this.blockEntityStacks[x][y][z];
                        ItemStack stack = itemTag == null ? new ItemStack(state.getBlock()) : ItemStack.of(itemTag);
                        InventoryHelper.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, stack);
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
                    int flags = isOnTheBoundary ? 3 : 2 | 4 | 16;
                    level.markAndNotifyBlock(pos, level.getChunkAt(pos), previousState, state, flags, 512);

                    // Special case for buttons and pressure plates to prevent them getting stuck
                    if(!level.isClientSide
                        && state.getBlock() instanceof AbstractButtonBlock
                        && state.hasProperty(AbstractButtonBlock.POWERED)
                        && state.getValue(AbstractButtonBlock.POWERED))
                        state.tick((ServerWorld)level, pos, level.random);
                    if(!level.isClientSide
                        && state.getBlock() instanceof PressurePlateBlock
                        && state.hasProperty(PressurePlateBlock.POWERED)
                        && state.getValue(PressurePlateBlock.POWERED))
                        state.tick((ServerWorld)level, pos, level.random);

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

    public List<ItemStack> getDrops(){
        List<ItemStack> drops = new ArrayList<>();
        for(int x = 0; x < this.xSize; x++){
            for(int y = 0; y < this.ySize; y++){
                for(int z = 0; z < this.zSize; z++){
                    if(this.blockStates[x][y][z] == null)
                        continue;
                    if(this.blockEntityStacks[x][y][z] != null)
                        drops.add(ItemStack.of(this.blockEntityStacks[x][y][z]));
                    else
                        drops.add(new ItemStack(this.blockStates[x][y][z].getBlock()));
                }
            }
        }
        return drops;
    }

    public CompoundNBT write(boolean forClient){
        CompoundNBT compound = new CompoundNBT();
        compound.putInt("xSize", this.xSize);
        compound.putInt("ySize", this.ySize);
        compound.putInt("zSize", this.zSize);
        ListNBT palette = new ListNBT();
        Map<BlockState,Integer> paletteIndices = new HashMap<>();
        int[] stateIndices = new int[this.xSize * this.ySize * this.zSize];
        ListNBT entityData = new ListNBT();
        for(int x = 0; x < this.xSize; x++){
            for(int y = 0; y < this.ySize; y++){
                for(int z = 0; z < this.zSize; z++){
                    int index = x * this.ySize * this.zSize + y * this.zSize + z;
                    BlockState state = this.blockStates[x][y][z];
                    if(state == null || state.getBlock() == Blocks.AIR)
                        state = Blocks.AIR.defaultBlockState();
                    if(!paletteIndices.containsKey(state)){
                        paletteIndices.put(state, palette.size());
                        palette.add(NBTUtil.writeBlockState(state));
                    }
                    stateIndices[index] = paletteIndices.get(state);
                    if(this.blockEntityData[x][y][z] != null){
                        CompoundNBT tag = new CompoundNBT();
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
        ListNBT collisionBoxList = new ListNBT();
        this.collisionBoxes.forEach(box -> collisionBoxList.add(writeBox(box)));
        compound.put("collisionBoxes", collisionBoxList);
        return compound;
    }

    public static ElevatorCage read(CompoundNBT compound, boolean isClientSide){
        int xSize = compound.getInt("xSize");
        int ySize = compound.getInt("ySize");
        int zSize = compound.getInt("zSize");
        // Older versions stored numeric block state ids rather than a palette
        boolean hasPalette = compound.contains("blockStatePalette");
        ListNBT paletteTag = compound.getList("blockStatePalette", Constants.NBT.TAG_COMPOUND);
        BlockState[] palette = new BlockState[paletteTag.size()];
        for(int i = 0; i < palette.length; i++)
            palette[i] = NBTUtil.readBlockState(paletteTag.getCompound(i));
        int[] stateIds = compound.getIntArray(hasPalette ? "blockStateIndices" : "blockStates");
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
        CompoundNBT[][][] entityTags = new CompoundNBT[xSize][ySize][zSize];
        CompoundNBT[][][] clientEntityTags = new CompoundNBT[xSize][ySize][zSize];
        CompoundNBT[][][] stackTags = new CompoundNBT[xSize][ySize][zSize];
        if(compound.contains("entityData", Constants.NBT.TAG_LIST)){
            ListNBT entityData = compound.getList("entityData", Constants.NBT.TAG_COMPOUND);
            for(INBT tag : entityData){
                int x = ((CompoundNBT)tag).getInt("x");
                int y = ((CompoundNBT)tag).getInt("y");
                int z = ((CompoundNBT)tag).getInt("z");
                entityTags[x][y][z] = ((CompoundNBT)tag).getCompound("data");
                // Older versions only stored the full data
                clientEntityTags[x][y][z] = ((CompoundNBT)tag).contains("clientData", Constants.NBT.TAG_COMPOUND) ? ((CompoundNBT)tag).getCompound("clientData") : entityTags[x][y][z];
                stackTags[x][y][z] = ((CompoundNBT)tag).getCompound("stack");
            }
        }
        ListNBT collisionBoxList = compound.getList("collisionBoxes", 10);
        List<AxisAlignedBB> collisionBoxes = collisionBoxList.stream()
            .map(CompoundNBT.class::cast)
            .map(ElevatorCage::readBox)
            .collect(Collectors.toList());
        return isClientSide ?
            new ClientElevatorCage(xSize, ySize, zSize, blockStates, entityTags, clientEntityTags, stackTags, collisionBoxes) :
            new ElevatorCage(xSize, ySize, zSize, blockStates, entityTags, clientEntityTags, stackTags, collisionBoxes);
    }

    private static CompoundNBT writeBox(AxisAlignedBB box){
        CompoundNBT compound = new CompoundNBT();
        compound.putDouble("x1", box.minX);
        compound.putDouble("y1", box.minY);
        compound.putDouble("z1", box.minZ);
        compound.putDouble("x2", box.maxX);
        compound.putDouble("y2", box.maxY);
        compound.putDouble("z2", box.maxZ);
        return compound;
    }

    private static AxisAlignedBB readBox(CompoundNBT compound){
        return new AxisAlignedBB(
            compound.getDouble("x1"),
            compound.getDouble("y1"),
            compound.getDouble("z1"),
            compound.getDouble("x2"),
            compound.getDouble("y2"),
            compound.getDouble("z2")
        );
    }
}
