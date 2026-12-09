package com.supermartijn642.movingelevators.elevator;

import com.supermartijn642.core.TextComponents;
import com.supermartijn642.movingelevators.MovingElevators;
import com.supermartijn642.movingelevators.MovingElevatorsConfig;
import com.supermartijn642.movingelevators.blocks.ControllerBlockEntity;
import com.supermartijn642.movingelevators.packets.PacketSyncElevatorMovement;
import it.unimi.dsi.fastutil.ints.Int2ObjectArrayMap;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.*;
import java.util.stream.IntStream;

/**
 * Created 4/7/2020 by SuperMartijn642
 */
public class ElevatorGroup {

    private static final int RE_SYNC_INTERVAL = 10;
    private static final double ACCELERATION = 0.05;
    private static final int CAGE_CHECK_INTERVAL = 20;
    private static final int MAX_CAGE_CHECKS_PER_TICK = 1;

    public final Level level;
    public final int x, z;
    public final Direction facing;

    private boolean isMoving = false;
    private int targetY;
    private double lastY;
    private double currentY;
    private double syncCurrentY = Integer.MAX_VALUE;
    private double targetSpeed = 0.2;
    private double speed = 0;
    private int cageSideOffset = 0, cageDepthOffset = 0, cageHeightOffset = -1;
    private int cageSizeX = 3, cageSizeY = 4, cageSizeZ = 3;
    private ElevatorCage cage = null;
    /**
     * The y coordinates of the controllers
     */
    private final ArrayList<Integer> floors = new ArrayList<>();
    private final ArrayList<FloorData> floorData = new ArrayList<>();
    private boolean shouldBeSynced = false;
    private boolean settingsChanged = false;
    private final Map<Integer,Set<BlockPos>> comparatorListeners = new Int2ObjectArrayMap<>();

    private int syncCounter = 0;
    private int tickCounter = 0;
    private int cageChecks = 0;

    public ElevatorGroup(Level level, int x, int z, Direction facing){
        this.level = level;
        this.x = x;
        this.z = z;
        this.facing = facing;
    }

    public void update(){
        this.tickCounter++;
        this.cageChecks = 0;
        if(!this.level.isClientSide && this.shouldBeSynced){
            this.shouldBeSynced = false;
            this.updateGroup();
            if(this.settingsChanged){
                this.settingsChanged = false;
                this.updateControllerSettings();
            }
        }

        if(this.isMoving){
            if(this.currentY != this.targetY)
                this.lastY = this.currentY;
            if(Math.abs(this.targetY - this.currentY) / this.speed < (this.speed - 0.01) / ACCELERATION)
                this.speed = Math.max(0.01, this.speed - ACCELERATION);
            else if(this.speed < this.targetSpeed)
                this.speed = Math.min(this.targetSpeed, this.speed + ACCELERATION);
            if(this.currentY == this.targetY)
                this.stopElevator();
            else if(Math.abs(this.targetY - this.currentY) < this.speed){
                this.currentY = this.targetY;
                this.moveElevator(this.lastY, this.currentY);
            }else{
                if(this.syncCurrentY != Integer.MAX_VALUE){
                    this.currentY = this.syncCurrentY;
                    this.syncCurrentY = Integer.MAX_VALUE;
                }else
                    this.currentY += Math.signum(this.targetY - this.currentY) * this.speed;
                this.moveElevator(this.lastY, this.currentY);
            }

            if(this.syncCounter >= RE_SYNC_INTERVAL){
                this.syncMovement();
                this.syncCounter = 0;
            }
            this.syncCounter++;
        }
    }

    private void moveElevator(double oldY, double newY){
        ElevatorCollisionHandler.handleEntityCollisions(this.level, this.cage.bounds, this.cage.collisionBoxes, this.getCageAnchorPos(oldY), new Vec3(this.x, newY - oldY, 0));
    }

    private void stopElevator(){
        this.isMoving = false;

        this.cage.place(this.level, this.getCageAnchorBlockPos(this.targetY));
        int floor = this.getFloorNumber(this.targetY);
        if(floor >= 0)
            this.floorData.get(floor).isCageAvailable = true;

        this.moveElevator(this.lastY, this.currentY);

        if(!this.level.isClientSide){
            this.level.updateNeighbourForOutputSignal(this.getPos(this.targetY), MovingElevators.elevator_block);
            for(BlockPos pos : this.comparatorListeners.getOrDefault(this.targetY, Collections.emptySet()))
                if(this.level.isLoaded(pos))
                    this.level.updateNeighbourForOutputSignal(pos, this.level.getBlockState(pos).getBlock());
            this.shouldBeSynced = true;
            Vec3 soundPos = this.getCageAnchorPos(this.targetY).add(this.cageSizeX / 2d, this.cageSizeY / 2d, this.cageSizeZ / 2d);
            this.level.playSound(null, soundPos.x, soundPos.y, soundPos.z, MovingElevators.arrive_sound, SoundSource.BLOCKS, 0.4f, 0.5f);
            this.syncCounter = 0;
        }
    }

    private void startElevator(int currentY, int targetY){
        if(this.level == null || this.isMoving)
            return;

        ElevatorCage cage = ElevatorCage.createCageAndClear(this.level, this.getCageAnchorBlockPos(currentY), this.cageSizeX, this.cageSizeY, this.cageSizeZ);
        if(cage == null)
            return;
        this.floorData.get(this.getFloorNumber(currentY)).isCageAvailable = false;

        this.cage = cage;
        this.isMoving = true;
        this.targetY = targetY;
        this.currentY = currentY;
        this.lastY = this.currentY;
        this.speed = 0;

        if(!this.level.isClientSide){
            this.level.updateNeighbourForOutputSignal(this.getPos(currentY), MovingElevators.elevator_block);
            for(BlockPos pos : this.comparatorListeners.getOrDefault(currentY, Collections.emptySet()))
                if(this.level.isLoaded(pos))
                    this.level.updateNeighbourForOutputSignal(pos, this.level.getBlockState(pos).getBlock());
            this.updateGroup();
        }
    }

    public void onButtonPress(boolean isUp, boolean isDown, int yLevel, Player requester){
        if(this.isMoving || !this.floors.contains(yLevel))
            return;

        ControllerBlockEntity entity = this.getEntity(yLevel);
        if(entity == null)
            return;
        int entityFloor = this.floors.indexOf(yLevel);

        if(isUp){
            if(this.isCageAvailableAt(entityFloor, true, requester)){
                for(int floor = entityFloor + 1; floor < this.floors.size(); floor++){
                    ControllerBlockEntity entity2 = this.getEntity(this.floors.get(floor));
                    if(entity2 != null){
                        if(this.canCageBePlacedAt(entity2, entity, requester))
                            this.startElevator(yLevel, this.floors.get(floor));
                        return;
                    }
                }
            }
        }else if(isDown){
            if(this.isCageAvailableAt(entityFloor, true, requester)){
                for(int floor = entityFloor - 1; floor >= 0; floor--){
                    ControllerBlockEntity entity2 = this.getEntity(this.floors.get(floor));
                    if(entity2 != null){
                        if(this.canCageBePlacedAt(entity2, entity, requester))
                            this.startElevator(yLevel, this.floors.get(floor));
                        return;
                    }
                }
            }
        }else{
            List<Integer> floorIndices = IntStream.range(0, this.floors.size()).boxed().sorted(Comparator.comparingInt(i -> Math.abs(this.floors.get(i) - yLevel))).toList();
            for(int floor : floorIndices){
                if(floor == entityFloor)
                    continue;
                if(this.isCageAvailableAt(floor, true, null)){
                    if(this.canCageBePlacedAt(entity, this.getEntityForFloor(floor), requester))
                        this.startElevator(this.getFloorYLevel(floor), yLevel);
                    return;
                }
            }
            if(requester instanceof ServerPlayer && !this.isCageAvailableAt(entityFloor, true, null))
                requester.displayClientMessage(TextComponents.translation("movingelevators.elevator.no_cabins").color(ChatFormatting.GRAY).get(), false);
        }
    }

    public void onDisplayPress(int yLevel, int floorOffset, Player requester){
        if(this.isMoving || !this.floors.contains(yLevel))
            return;

        int floor = this.floors.indexOf(yLevel);
        if(floorOffset == 0){
            this.onButtonPress(false, false, yLevel, requester);
            return;
        }

        int toFloor = floor + floorOffset;
        if(toFloor < 0 || toFloor >= this.floors.size())
            return;

        ControllerBlockEntity entity = this.getEntity(yLevel);
        int toY = this.floors.get(toFloor);
        ControllerBlockEntity toEntity = this.getEntity(toY);
        if(entity != null && toEntity != null && this.isCageAvailableAt(floor, true, requester) && this.canCageBePlacedAt(toEntity, entity, requester))
            this.startElevator(yLevel, toY);
    }

    public void remove(ControllerBlockEntity entity){
        int floor = this.getFloorNumber(entity.getBlockPos().getY());
        if(floor >= 0)
            this.removeFloor(floor);
    }

    private void removeFloor(int floor){
        this.floors.remove(floor);
        this.floorData.remove(floor);
        if(this.floors.isEmpty()){
            if(this.isMoving){
                Vec3 spawnPos = this.getCageAnchorPos(this.targetY).add(this.cageSizeX / 2d, this.cageSizeY / 2d, this.cageSizeZ / 2d);
                this.cage.getDrops(this.level.registryAccess()).forEach(stack -> {
                    ItemEntity itemEntity = new ItemEntity(this.level, spawnPos.x, spawnPos.y, spawnPos.z, stack);
                    this.level.addFreshEntity(itemEntity);
                });
            }
        }else
            this.shouldBeSynced = true;
    }

    public void add(ControllerBlockEntity entity){
        if(entity == null)
            return;
        int y = entity.getBlockPos().getY();
        if(this.floors.contains(y))
            return;
        FloorData floorData = new FloorData(entity.getFloorName(), entity.getDisplayLabelColor());
        for(int i = 0; i < this.floors.size(); i++){
            if(y < this.floors.get(i)){
                this.floors.add(i, y);
                this.floorData.add(i, floorData);
                break;
            }
        }
        if(!this.floors.contains(y)){
            this.floors.add(y);
            this.floorData.add(floorData);
        }
        this.shouldBeSynced = true;
    }

    public void updateFloorData(ControllerBlockEntity entity, String name, DyeColor color){
        int floor = this.getFloorNumber(entity.getBlockPos().getY());
        if(floor == -1)
            return;
        FloorData data = this.floorData.get(floor);
        if(!Objects.equals(name, data.name) || color != data.color){
            data.name = name;
            data.color = color;
            this.shouldBeSynced = true;
        }
    }

    public boolean isMoving(){
        return this.isMoving;
    }

    public double getLastY(){
        return this.lastY;
    }

    public double getCurrentY(){
        return this.currentY;
    }

    public void updateCurrentY(double y, double speed){
        if(this.isMoving && (this.currentY < this.lastY ? y < this.currentY : y > this.currentY) && speed >= this.speed){
            this.syncCurrentY = y;
            this.speed = speed;
        }
    }

    public ElevatorCage getCage(){
        return this.cage;
    }

    public double getTargetSpeed(){
        return this.targetSpeed;
    }

    public void setTargetSpeed(double targetSpeed){
        this.targetSpeed = targetSpeed;
        this.shouldBeSynced = true;
        this.settingsChanged = true;
    }

    public int getCageSideOffset(){
        return this.cageSideOffset;
    }

    private int getMaxCageSideOffset(){
        return 2 + (this.facing == Direction.NORTH || this.facing == Direction.WEST ? (this.getCageWidth() - 1) / 2 : (int)Math.ceil((this.getCageWidth() - 1) / 2f));
    }

    private int getMinCageSideOffset(){
        return -2 - (this.facing == Direction.NORTH || this.facing == Direction.WEST ? (int)Math.ceil((this.getCageWidth() - 1) / 2f) : (this.getCageWidth() - 1) / 2);
    }

    public boolean canIncreaseCageSideOffset(){
        return !this.isMoving() && this.cageSideOffset < this.getMaxCageSideOffset();
    }

    public void increaseCageSideOffset(){
        if(this.canIncreaseCageSideOffset()){
            this.cageSideOffset++;
            this.shouldBeSynced = true;
            this.settingsChanged = true;
        }
    }

    public boolean canDecreaseCageSideOffset(){
        return !this.isMoving() && this.cageSideOffset > this.getMinCageSideOffset();
    }

    public void decreaseCageSideOffset(){
        if(this.canDecreaseCageSideOffset()){
            this.cageSideOffset--;
            this.shouldBeSynced = true;
            this.settingsChanged = true;
        }
    }

    public int getCageDepthOffset(){
        return this.cageDepthOffset;
    }

    public boolean canIncreaseCageDepthOffset(){
        return !this.isMoving() && this.cageDepthOffset < 2;
    }

    public void increaseCageDepthOffset(){
        if(this.canIncreaseCageDepthOffset()){
            this.cageDepthOffset++;
            this.shouldBeSynced = true;
            this.settingsChanged = true;
        }
    }

    public boolean canDecreaseCageDepthOffset(){
        return !this.isMoving() && this.cageDepthOffset > 0;
    }

    public void decreaseCageDepthOffset(){
        if(this.canDecreaseCageDepthOffset()){
            this.cageDepthOffset--;
            this.shouldBeSynced = true;
            this.settingsChanged = true;
        }
    }

    public int getCageHeightOffset(){
        return this.cageHeightOffset;
    }

    public boolean canIncreaseCageHeightOffset(){
        return !this.isMoving() && this.cageHeightOffset < 3;
    }

    public void increaseCageHeightOffset(){
        if(this.canIncreaseCageHeightOffset()){
            this.cageHeightOffset++;
            this.shouldBeSynced = true;
            this.settingsChanged = true;
        }
    }

    public boolean canDecreaseCageHeightOffset(){
        return !this.isMoving() && this.cageHeightOffset > -this.cageSizeY;
    }

    public void decreaseCageHeightOffset(){
        if(this.canDecreaseCageHeightOffset()){
            this.cageHeightOffset--;
            this.shouldBeSynced = true;
            this.settingsChanged = true;
        }
    }

    public int getCageWidth(){
        return this.facing.getAxis() == Direction.Axis.X ? this.cageSizeZ : this.cageSizeX;
    }

    public boolean canIncreaseCageWidth(){
        return !this.isMoving && this.getCageWidth() < MovingElevatorsConfig.maxCabinHorizontalSize.get();
    }

    public void increaseCageWidth(){
        if(!this.isMoving && this.canIncreaseCageWidth()){
            if(this.facing.getAxis() == Direction.Axis.X)
                this.cageSizeZ++;
            else
                this.cageSizeX++;
            this.shouldBeSynced = true;
            this.settingsChanged = true;
        }
    }

    public boolean canDecreaseCageWidth(){
        return !this.isMoving && this.getCageWidth() > 1;
    }

    public void decreaseCageWidth(){
        if(!this.isMoving && this.canDecreaseCageWidth()){
            if(this.facing.getAxis() == Direction.Axis.X)
                this.cageSizeZ--;
            else
                this.cageSizeX--;
            if(this.cageSideOffset > this.getMaxCageSideOffset())
                this.cageSideOffset = this.getMaxCageSideOffset();
            else if(this.cageSideOffset < this.getMinCageSideOffset())
                this.cageSideOffset = this.getMinCageSideOffset();
            this.shouldBeSynced = true;
            this.settingsChanged = true;
        }
    }

    public int getCageDepth(){
        return this.facing.getAxis() == Direction.Axis.X ? this.cageSizeX : this.cageSizeZ;
    }

    public boolean canIncreaseCageDepth(){
        return !this.isMoving && this.getCageDepth() < MovingElevatorsConfig.maxCabinHorizontalSize.get();
    }

    public void increaseCageDepth(){
        if(!this.isMoving && this.canIncreaseCageDepth()){
            if(this.facing.getAxis() == Direction.Axis.X)
                this.cageSizeX++;
            else
                this.cageSizeZ++;
            this.shouldBeSynced = true;
            this.settingsChanged = true;
        }
    }

    public boolean canDecreaseCageDepth(){
        return !this.isMoving && this.getCageDepth() > 1;
    }

    public void decreaseCageDepth(){
        if(!this.isMoving && this.canDecreaseCageDepth()){
            if(this.facing.getAxis() == Direction.Axis.X)
                this.cageSizeX--;
            else
                this.cageSizeZ--;
            this.shouldBeSynced = true;
            this.settingsChanged = true;
        }
    }

    public int getCageHeight(){
        return this.getCageSizeY();
    }

    public boolean canIncreaseCageHeight(){
        return !this.isMoving && this.cageSizeY < MovingElevatorsConfig.maxCabinVerticalSize.get();
    }

    public void increaseCageHeight(){
        if(!this.isMoving && this.canIncreaseCageHeight()){
            this.cageSizeY++;
            this.shouldBeSynced = true;
            this.settingsChanged = true;
        }
    }

    public boolean canDecreaseCageHeight(){
        return !this.isMoving && this.cageSizeY > 1;
    }

    public void decreaseCageHeight(){
        if(!this.isMoving && this.canDecreaseCageHeight()){
            this.cageSizeY--;
            if(this.cageHeightOffset < -this.cageSizeY)
                this.cageHeightOffset = -this.cageSizeY;
            this.shouldBeSynced = true;
            this.settingsChanged = true;
        }
    }

    public int getCageSizeX(){
        return this.cageSizeX;
    }

    public int getCageSizeY(){
        return this.cageSizeY;
    }

    public int getCageSizeZ(){
        return this.cageSizeZ;
    }

    public DyeColor getFloorDisplayColor(int floor){
        return this.floorData.get(floor).color;
    }

    public String getFloorDisplayName(int floor){
        return this.floorData.get(floor).name;
    }

    /**
     * @param y y-level of the elevator controller
     */
    public BlockPos getCageAnchorBlockPos(int y){
        int x = 0, z = 0;
        if(this.facing == Direction.NORTH){
            x = this.x - this.cageSizeX / 2 - this.cageSideOffset;
            z = this.z - this.cageSizeZ - this.cageDepthOffset;
        }else if(this.facing == Direction.SOUTH){
            x = this.x - this.cageSizeX / 2 + this.cageSideOffset;
            z = this.z + 1 + this.cageDepthOffset;
        }else if(this.facing == Direction.WEST){
            x = this.x - this.cageSizeX - this.cageDepthOffset;
            z = this.z - this.cageSizeZ / 2 + this.cageSideOffset;
        }else if(this.facing == Direction.EAST){
            x = this.x + 1 + this.cageDepthOffset;
            z = this.z - this.cageSizeZ / 2 - this.cageSideOffset;
        }
        y += this.cageHeightOffset;
        return new BlockPos(x, y, z);
    }

    public Vec3 getCageAnchorPos(double y){
        BlockPos pos = this.getCageAnchorBlockPos(0);
        return new Vec3(pos.getX(), y + this.cageHeightOffset, pos.getZ());
    }

    /**
     * @return whether the blocks at the given floor are suitable for a cage
     */
    public boolean isCageAvailableAt(int floor, boolean forceRefresh, Player requester){
        FloorData floorData = this.floorData.get(floor);
        if(forceRefresh || (this.tickCounter - floorData.lastCageCheck > CAGE_CHECK_INTERVAL && this.cageChecks < MAX_CAGE_CHECKS_PER_TICK && this.level.isLoaded(this.getPos(this.getFloorYLevel(floor))))){
            boolean isCageAvailable = ElevatorCage.canCreateCage(this.level, this.getCageAnchorBlockPos(this.getFloorYLevel(floor)), this.cageSizeX, this.cageSizeY, this.cageSizeZ, requester);
            if(isCageAvailable != floorData.isCageAvailable)
                this.shouldBeSynced = true;
            floorData.isCageAvailable = isCageAvailable;
            floorData.lastCageCheck = this.tickCounter;
        }
        return floorData.isCageAvailable;
    }

    /**
     * @return whether the blocks at the given floor are suitable for a cage
     */
    public boolean isCageAvailableAt(int floor){
        return this.isCageAvailableAt(floor, false, null);
    }

    /**
     * @param entity the entity that the cage would be placed in front of
     * @param from   the entity that the cage originates from, overlapping space in cage area will be ignored
     * @return whether there is enough space for the cage to be placed in front
     * of the given {@code entity}
     */
    public boolean canCageBePlacedAt(ControllerBlockEntity entity, ControllerBlockEntity from, Player requester){
        BlockPos startPos = this.getCageAnchorBlockPos(entity.getBlockPos().getY());
        int minY = 0, maxY = this.cageSizeY;
        if(from != null){
            int y = this.getCageAnchorBlockPos(from.getBlockPos().getY()).getY();
            if(y > startPos.getY() && y < startPos.getY() + this.cageSizeY)
                maxY = y - startPos.getY();
            else if(y < startPos.getY() && y + this.cageSizeY > startPos.getY())
                minY = y + this.cageSizeY - startPos.getY();
        }
        for(int x = 0; x < this.cageSizeX; x++){
            for(int y = minY; y < maxY; y++){
                for(int z = 0; z < this.cageSizeZ; z++){
                    BlockState state = this.level.getBlockState(startPos.offset(x, y, z));
                    if(!this.level.isEmptyBlock(startPos.offset(x, y, z)) && !(state.canBeReplaced() && !state.hasBlockEntity())){
                        if(requester instanceof ServerPlayer){
                            Component block = TextComponents.block(state.getBlock()).color(ChatFormatting.GOLD).get();
                            Component position = TextComponents.string("(").color(ChatFormatting.GRAY)
                                .append(TextComponents.number(startPos.getX() + x).color(ChatFormatting.GOLD).get()).string(",").color(ChatFormatting.GRAY)
                                .append(TextComponents.number(startPos.getY() + y).color(ChatFormatting.GOLD).get()).string(",").color(ChatFormatting.GRAY)
                                .append(TextComponents.number(startPos.getZ() + z).color(ChatFormatting.GOLD).get()).string(")").color(ChatFormatting.GRAY).get();
                            requester.displayClientMessage(TextComponents.translation("movingelevators.elevator.obstructed", block, position).color(ChatFormatting.GRAY).get(), false);
                        }
                        return false;
                    }
                }
            }
        }
        return true;
    }

    public void addComparatorListener(int floorYLevel, BlockPos blockPos){
        this.comparatorListeners.putIfAbsent(floorYLevel, new HashSet<>());
        this.comparatorListeners.get(floorYLevel).add(blockPos);
    }

    public boolean removeComparatorListener(BlockPos blockPos){
        boolean removed = false;
        Iterator<Set<BlockPos>> iterator = this.comparatorListeners.values().iterator();
        while(iterator.hasNext()){
            Set<BlockPos> positions = iterator.next();
            if(positions.remove(blockPos)){
                removed = true;
                if(positions.isEmpty())
                    iterator.remove();
            }
        }
        return removed;
    }

    public CompoundTag write(boolean forClient){
        CompoundTag compound = new CompoundTag();
        compound.putBoolean("isMoving", this.isMoving);
        if(this.isMoving){
            compound.putInt("targetY", this.targetY);
            compound.putDouble("lastY", this.lastY);
            compound.putDouble("currentY", this.currentY);
            compound.put("cage", this.cage.write(forClient));
        }
        compound.putDouble("targetSpeed", this.targetSpeed);
        compound.putDouble("speed", this.speed);
        compound.putInt("cageSideOffset", this.cageSideOffset);
        compound.putInt("cageDepthOffset", this.cageDepthOffset);
        compound.putInt("cageHeightOffset", this.cageHeightOffset);
        compound.putInt("cageSizeX", this.cageSizeX);
        compound.putInt("cageSizeY", this.cageSizeY);
        compound.putInt("cageSizeZ", this.cageSizeZ);
        compound.putIntArray("floors", this.floors);
        ListTag floorDataTag = new ListTag();
        for(FloorData floorDatum : this.floorData)
            floorDataTag.add(floorDatum.write());
        compound.put("floorData", floorDataTag);
        return compound;
    }

    public void read(CompoundTag compound){
        if(compound.contains("moving")){ // old version stuff
            this.isMoving = compound.getBoolean("moving");
            int size = compound.getInt("size");
            if(this.isMoving){
                this.targetY = compound.getInt("targetY");
                this.lastY = compound.getDouble("lastY");
                this.currentY = compound.getDouble("currentY");
                BlockState[][][] blockStates = new BlockState[size][1][size];
                VoxelShape shape = Shapes.empty();
                for(int x = 0; x < size; x++){
                    for(int z = 0; z < size; z++){
                        BlockState state = Block.stateById(compound.getInt("platform" + x + "," + z));
                        if(state.getBlock() != Blocks.AIR){
                            blockStates[x][0][z] = state;
                            shape = Shapes.joinUnoptimized(shape, state.getCollisionShape(this.level, this.getPos((int)this.currentY)), BooleanOp.OR);
                        }
                    }
                }
                shape.optimize();
                this.cage = this.level.isClientSide ?
                    new ClientElevatorCage(size, 1, size, blockStates, new CompoundTag[size][1][size], new CompoundTag[size][1][size], new CompoundTag[size][1][size], shape.toAabbs()) :
                    new ElevatorCage(size, 1, size, blockStates, new CompoundTag[size][1][size], new CompoundTag[size][1][size], new CompoundTag[size][1][size], shape.toAabbs());
            }
            this.targetSpeed = compound.getDouble("speed");
            this.speed = this.targetSpeed;
            this.cageSizeX = this.cageSizeZ = size;
            this.cageSizeY = 1;
        }else{
            this.isMoving = compound.getBoolean("isMoving");
            if(this.isMoving){
                this.targetY = compound.getInt("targetY");
                this.lastY = compound.getDouble("lastY");
                this.currentY = compound.getDouble("currentY");
                this.cage = ElevatorCage.read(compound.getCompound("cage"), this.level.isClientSide);
            }
            this.targetSpeed = compound.getDouble("targetSpeed");
            this.speed = compound.getDouble("speed");
            this.cageSideOffset = compound.getInt("cageSideOffset");
            this.cageDepthOffset = compound.getInt("cageDepthOffset");
            this.cageHeightOffset = compound.getInt("cageHeightOffset");
            this.cageSizeX = compound.getInt("cageSizeX");
            this.cageSizeY = compound.getInt("cageSizeY");
            this.cageSizeZ = compound.getInt("cageSizeZ");
        }
        this.floors.clear();
        for(int y : compound.getIntArray("floors"))
            this.floors.add(y);
        this.floorData.clear();
        if(compound.contains("floorData", Tag.TAG_LIST)){
            ListTag floorDataTag = (ListTag)compound.get("floorData");
            for(Tag data : floorDataTag)
                this.floorData.add(FloorData.read((CompoundTag)data));
        }else{
            for(int i = 0; i < this.floors.size(); i++)
                this.floorData.add(new FloorData(null, DyeColor.GRAY));
        }
    }

    /**
     * Writes the cabin size, offsets, and speed relative to the group's facing, to be stored in the controllers
     */
    public CompoundTag writeSettings(){
        CompoundTag tag = new CompoundTag();
        tag.putInt("cageWidth", this.getCageWidth());
        tag.putInt("cageDepth", this.getCageDepth());
        tag.putInt("cageHeight", this.cageSizeY);
        tag.putInt("cageSideOffset", this.cageSideOffset);
        tag.putInt("cageDepthOffset", this.cageDepthOffset);
        tag.putInt("cageHeightOffset", this.cageHeightOffset);
        tag.putDouble("targetSpeed", this.targetSpeed);
        return tag;
    }

    public void readSettings(CompoundTag tag){
        if(this.isMoving)
            return;
        int width = Math.max(1, Math.min(MovingElevatorsConfig.maxCabinHorizontalSize.get(), tag.contains("cageWidth", Tag.TAG_INT) ? tag.getInt("cageWidth") : this.getCageWidth()));
        int depth = Math.max(1, Math.min(MovingElevatorsConfig.maxCabinHorizontalSize.get(), tag.contains("cageDepth", Tag.TAG_INT) ? tag.getInt("cageDepth") : this.getCageDepth()));
        if(this.facing.getAxis() == Direction.Axis.X){
            this.cageSizeX = depth;
            this.cageSizeZ = width;
        }else{
            this.cageSizeX = width;
            this.cageSizeZ = depth;
        }
        this.cageSizeY = Math.max(1, Math.min(MovingElevatorsConfig.maxCabinVerticalSize.get(), tag.contains("cageHeight", Tag.TAG_INT) ? tag.getInt("cageHeight") : this.cageSizeY));
        this.cageSideOffset = Math.max(this.getMinCageSideOffset(), Math.min(this.getMaxCageSideOffset(), tag.contains("cageSideOffset", Tag.TAG_INT) ? tag.getInt("cageSideOffset") : this.cageSideOffset));
        this.cageDepthOffset = Math.max(0, Math.min(2, tag.contains("cageDepthOffset", Tag.TAG_INT) ? tag.getInt("cageDepthOffset") : this.cageDepthOffset));
        this.cageHeightOffset = Math.max(-this.cageSizeY, Math.min(3, tag.contains("cageHeightOffset", Tag.TAG_INT) ? tag.getInt("cageHeightOffset") : this.cageHeightOffset));
        this.targetSpeed = Math.max(0.1, Math.min(1, tag.contains("targetSpeed", Tag.TAG_DOUBLE) ? tag.getDouble("targetSpeed") : this.targetSpeed));
        this.shouldBeSynced = true;
    }

    /**
     * Converts settings written by {@link #writeSettings()} from one facing to another, optionally mirroring them
     */
    public static CompoundTag transformSettings(CompoundTag tag, Direction from, Direction to, boolean mirror){
        CompoundTag settings = tag.copy();
        int width = tag.contains("cageWidth", Tag.TAG_INT) ? tag.getInt("cageWidth") : 3;
        // The side offset is not symmetric for even widths, hence convert it through the cabin's lowest offset to the controller's right
        int rightOffset = tag.getInt("cageSideOffset") - getCageSideOffsetBase(from, width);
        if(mirror)
            rightOffset = -rightOffset - width + 1;
        settings.putInt("cageSideOffset", rightOffset + getCageSideOffsetBase(to, width));
        return settings;
    }

    private static int getCageSideOffsetBase(Direction facing, int width){
        return facing == Direction.SOUTH || facing == Direction.WEST ? width / 2 : (width - 1) / 2;
    }

    private void updateControllerSettings(){
        CompoundTag settings = this.writeSettings();
        for(int y : this.floors){
            if(this.level.isLoaded(this.getPos(y))){
                ControllerBlockEntity entity = this.getEntity(y);
                if(entity != null)
                    entity.setGroupSettings(settings);
            }
        }
    }

    private BlockPos getPos(int y){
        return new BlockPos(this.x, y, this.z);
    }

    private ControllerBlockEntity getEntity(int y){
        if(this.level == null)
            return null;
        BlockEntity entity = this.level.getBlockEntity(this.getPos(y));
        return entity instanceof ControllerBlockEntity ? (ControllerBlockEntity)entity : null;
    }

    public int getFloorCount(){
        return this.floors.size();
    }

    public int getFloorNumber(int y){
        return this.floors.indexOf(y);
    }

    public int getClosestFloorNumber(int y){
        if(y < this.floors.get(0))
            return 0;
        for(int floor = 1; floor < this.floors.size(); floor++){
            if(y < (this.floors.get(floor - 1) + this.floors.get(floor)) / 2)
                return floor - 1;
        }
        return this.floors.size() - 1; // this should never be reached
    }

    public int getFloorYLevel(int floor){
        return this.floors.get(floor);
    }

    public ControllerBlockEntity getEntityForFloor(int floor){
        if(floor < 0 || floor >= this.floors.size())
            return null;
        return this.getEntity(this.floors.get(floor));
    }

    public boolean hasControllerAt(int yLevel){
        return this.floors.contains(yLevel);
    }

    private void updateGroup(){
        ElevatorGroupCapability.get(this.level).updateGroup(this);
    }

    private void syncMovement(){
        if(!this.level.isClientSide)
            MovingElevators.CHANNEL.sendToDimension(this.level.dimension(), new PacketSyncElevatorMovement(this.x, this.z, this.facing, this.currentY, this.speed));
    }

    public void validateControllersExist(ChunkAccess chunk){
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(this.x, 0, this.z);
        for(int floor = this.floors.size() - 1; floor >= 0; floor--){
            pos.setY(this.floors.get(floor));
            if(!(chunk.getBlockEntity(pos) instanceof ControllerBlockEntity))
                this.removeFloor(floor);
        }
    }

    private static class FloorData {

        public String name;
        public DyeColor color;
        public boolean isCageAvailable;
        public int lastCageCheck = -1;

        public FloorData(String name, DyeColor color, boolean isCageAvailable){
            this.name = name;
            this.color = color;
            this.isCageAvailable = isCageAvailable;
        }

        public FloorData(String name, DyeColor color){
            this(name, color, false);
        }

        public CompoundTag write(){
            CompoundTag tag = new CompoundTag();
            if(this.name != null)
                tag.putString("name", this.name);
            tag.putInt("color", this.color.getId());
            tag.putBoolean("isCageAvailable", this.isCageAvailable);
            return tag;
        }

        public static FloorData read(CompoundTag tag){
            return new FloorData(
                tag.contains("name") ? tag.getString("name") : null,
                DyeColor.byId(tag.getInt("color")),
                tag.contains("isCageAvailable") && tag.getBoolean("isCageAvailable")
            );
        }
    }
}
