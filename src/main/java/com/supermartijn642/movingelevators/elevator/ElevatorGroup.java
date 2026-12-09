package com.supermartijn642.movingelevators.elevator;

import com.supermartijn642.core.TextComponents;
import com.supermartijn642.core.block.BlockShape;
import com.supermartijn642.movingelevators.MovingElevators;
import com.supermartijn642.movingelevators.MovingElevatorsConfig;
import com.supermartijn642.movingelevators.blocks.ControllerBlockEntity;
import com.supermartijn642.movingelevators.packets.PacketSyncElevatorMovement;
import it.unimi.dsi.fastutil.ints.Int2ObjectArrayMap;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.util.Constants;

import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Created 4/7/2020 by SuperMartijn642
 */
public class ElevatorGroup {

    private static final int RE_SYNC_INTERVAL = 10;
    private static final double ACCELERATION = 0.05;
    private static final int CAGE_CHECK_INTERVAL = 20;
    private static final int MAX_CAGE_CHECKS_PER_TICK = 1;

    public final World level;
    public final int x, z;
    public final EnumFacing facing;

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

    public ElevatorGroup(World level, int x, int z, EnumFacing facing){
        this.level = level;
        this.x = x;
        this.z = z;
        this.facing = facing;
    }

    public void update(){
        this.tickCounter++;
        this.cageChecks = 0;
        if(!this.level.isRemote && this.shouldBeSynced){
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
        ElevatorCollisionHandler.handleEntityCollisions(this.level, this.cage.bounds, this.cage.collisionBoxes, this.getCageAnchorPos(oldY), new Vec3d(this.x, newY - oldY, 0));
    }

    private void stopElevator(){
        this.isMoving = false;

        this.cage.place(this.level, this.getCageAnchorBlockPos(this.targetY));
        int floor = this.getFloorNumber(this.targetY);
        if(floor >= 0)
            this.floorData.get(floor).isCageAvailable = true;

        this.moveElevator(this.lastY, this.currentY);

        if(!this.level.isRemote){
            this.level.updateComparatorOutputLevel(this.getPos(this.targetY), MovingElevators.elevator_block);
            for(BlockPos pos : this.comparatorListeners.getOrDefault(this.targetY, Collections.emptySet()))
                if(this.level.isBlockLoaded(pos))
                    this.level.updateComparatorOutputLevel(pos, this.level.getBlockState(pos).getBlock());
            this.shouldBeSynced = true;
            Vec3d soundPos = this.getCageAnchorPos(this.targetY).addVector(this.cageSizeX / 2d, this.cageSizeY / 2d, this.cageSizeZ / 2d);
            this.level.playSound(null, soundPos.x, soundPos.y, soundPos.z, MovingElevators.arrive_sound, SoundCategory.BLOCKS, 0.4f, 0.5f);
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

        if(!this.level.isRemote){
            this.level.updateComparatorOutputLevel(this.getPos(currentY), MovingElevators.elevator_block);
            for(BlockPos pos : this.comparatorListeners.getOrDefault(currentY, Collections.emptySet()))
                if(this.level.isBlockLoaded(pos))
                    this.level.updateComparatorOutputLevel(pos, this.level.getBlockState(pos).getBlock());
            this.updateGroup();
        }
    }

    public void onButtonPress(boolean isUp, boolean isDown, int yLevel, EntityPlayer requester){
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
            List<Integer> floorIndices = IntStream.range(0, this.floors.size()).boxed().sorted(Comparator.comparingInt(i -> Math.abs(this.floors.get(i) - yLevel))).collect(Collectors.toList());
            for(int floor : floorIndices){
                if(floor == entityFloor)
                    continue;
                if(this.isCageAvailableAt(floor, true, null)){
                    if(this.canCageBePlacedAt(entity, this.getEntityForFloor(floor), requester))
                        this.startElevator(this.getFloorYLevel(floor), yLevel);
                    return;
                }
            }
            if(requester instanceof EntityPlayerMP && !this.isCageAvailableAt(entityFloor, true, null))
                requester.sendStatusMessage(TextComponents.translation("movingelevators.elevator.no_cabins").color(TextFormatting.GRAY).get(), false);
        }
    }

    public void onDisplayPress(int yLevel, int floorOffset, EntityPlayer requester){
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
        int floor = this.getFloorNumber(entity.getPos().getY());
        if(floor >= 0)
            this.removeFloor(floor);
    }

    private void removeFloor(int floor){
        this.floors.remove(floor);
        this.floorData.remove(floor);
        if(this.floors.isEmpty()){
            if(this.isMoving){
                Vec3d spawnPos = this.getCageAnchorPos(this.targetY).addVector(this.cageSizeX / 2d, this.cageSizeY / 2d, this.cageSizeZ / 2d);
                this.cage.getDrops().forEach(stack -> {
                    EntityItem itemEntity = new EntityItem(this.level, spawnPos.x, spawnPos.y, spawnPos.z, stack);
                    this.level.spawnEntity(itemEntity);
                });
            }
        }else
            this.shouldBeSynced = true;
    }

    public void add(ControllerBlockEntity entity){
        if(entity == null)
            return;
        int y = entity.getPos().getY();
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

    public void updateFloorData(ControllerBlockEntity entity, String name, EnumDyeColor color){
        int floor = this.getFloorNumber(entity.getPos().getY());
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
        return 2 + (this.facing == EnumFacing.NORTH || this.facing == EnumFacing.WEST ? (this.getCageWidth() - 1) / 2 : (int)Math.ceil((this.getCageWidth() - 1) / 2f));
    }

    private int getMinCageSideOffset(){
        return -2 - (this.facing == EnumFacing.NORTH || this.facing == EnumFacing.WEST ? (int)Math.ceil((this.getCageWidth() - 1) / 2f) : (this.getCageWidth() - 1) / 2);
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
        return this.facing.getAxis() == EnumFacing.Axis.X ? this.cageSizeZ : this.cageSizeX;
    }

    public boolean canIncreaseCageWidth(){
        return !this.isMoving && this.getCageWidth() < MovingElevatorsConfig.maxCabinHorizontalSize.get();
    }

    public void increaseCageWidth(){
        if(!this.isMoving && this.canIncreaseCageWidth()){
            if(this.facing.getAxis() == EnumFacing.Axis.X)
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
            if(this.facing.getAxis() == EnumFacing.Axis.X)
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
        return this.facing.getAxis() == EnumFacing.Axis.X ? this.cageSizeX : this.cageSizeZ;
    }

    public boolean canIncreaseCageDepth(){
        return !this.isMoving && this.getCageDepth() < MovingElevatorsConfig.maxCabinHorizontalSize.get();
    }

    public void increaseCageDepth(){
        if(!this.isMoving && this.canIncreaseCageDepth()){
            if(this.facing.getAxis() == EnumFacing.Axis.X)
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
            if(this.facing.getAxis() == EnumFacing.Axis.X)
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

    public EnumDyeColor getFloorDisplayColor(int floor){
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
        if(this.facing == EnumFacing.NORTH){
            x = this.x - this.cageSizeX / 2 - this.cageSideOffset;
            z = this.z - this.cageSizeZ - this.cageDepthOffset;
        }else if(this.facing == EnumFacing.SOUTH){
            x = this.x - this.cageSizeX / 2 + this.cageSideOffset;
            z = this.z + 1 + this.cageDepthOffset;
        }else if(this.facing == EnumFacing.WEST){
            x = this.x - this.cageSizeX - this.cageDepthOffset;
            z = this.z - this.cageSizeZ / 2 + this.cageSideOffset;
        }else if(this.facing == EnumFacing.EAST){
            x = this.x + 1 + this.cageDepthOffset;
            z = this.z - this.cageSizeZ / 2 - this.cageSideOffset;
        }
        y += this.cageHeightOffset;
        return new BlockPos(x, y, z);
    }

    public Vec3d getCageAnchorPos(double y){
        BlockPos pos = this.getCageAnchorBlockPos(0);
        return new Vec3d(pos.getX(), y + this.cageHeightOffset, pos.getZ());
    }

    /**
     * @return whether the blocks at the given floor are suitable for a cage
     */
    public boolean isCageAvailableAt(int floor, boolean forceRefresh, EntityPlayer requester){
        FloorData floorData = this.floorData.get(floor);
        if(forceRefresh || (this.tickCounter - floorData.lastCageCheck > CAGE_CHECK_INTERVAL && this.cageChecks < MAX_CAGE_CHECKS_PER_TICK && this.level.isBlockLoaded(this.getPos(this.getFloorYLevel(floor))))){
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
    public boolean canCageBePlacedAt(ControllerBlockEntity entity, ControllerBlockEntity from, EntityPlayer requester){
        BlockPos startPos = this.getCageAnchorBlockPos(entity.getPos().getY());
        int minY = 0, maxY = this.cageSizeY;
        if(from != null){
            int y = this.getCageAnchorBlockPos(from.getPos().getY()).getY();
            if(y > startPos.getY() && y < startPos.getY() + this.cageSizeY)
                maxY = y - startPos.getY();
            else if(y < startPos.getY() && y + this.cageSizeY > startPos.getY())
                minY = y + this.cageSizeY - startPos.getY();
        }
        for(int x = 0; x < this.cageSizeX; x++){
            for(int y = minY; y < maxY; y++){
                for(int z = 0; z < this.cageSizeZ; z++){
                    IBlockState state = this.level.getBlockState(startPos.add(x, y, z));
                    if(!this.level.isAirBlock(startPos.add(x, y, z)) && !(state.getBlock().isReplaceable(this.level, startPos.add(x, y, z)) && !state.getBlock().hasTileEntity(state))){
                        if(requester instanceof EntityPlayerMP){
                            ITextComponent block = TextComponents.block(state.getBlock()).color(TextFormatting.GOLD).get();
                            ITextComponent position = TextComponents.string("(").color(TextFormatting.GRAY)
                                .append(TextComponents.number(startPos.getX() + x).color(TextFormatting.GOLD).get()).string(",").color(TextFormatting.GRAY)
                                .append(TextComponents.number(startPos.getY() + y).color(TextFormatting.GOLD).get()).string(",").color(TextFormatting.GRAY)
                                .append(TextComponents.number(startPos.getZ() + z).color(TextFormatting.GOLD).get()).string(")").color(TextFormatting.GRAY).get();
                            requester.sendStatusMessage(TextComponents.translation("movingelevators.elevator.obstructed", block, position).color(TextFormatting.GRAY).get(), false);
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
        if(positions.remove(blockPos))
            removed = true;
    }
    return removed;
}

public NBTTagCompound write(boolean forClient){
    NBTTagCompound compound = new NBTTagCompound();
    compound.setBoolean("isMoving", this.isMoving);
    if(this.isMoving){
        compound.setInteger("targetY", this.targetY);
        compound.setDouble("lastY", this.lastY);
        compound.setDouble("currentY", this.currentY);
        compound.setTag("cage", this.cage.write(forClient));
    }
    compound.setDouble("targetSpeed", this.targetSpeed);
    compound.setDouble("speed", this.speed);
    compound.setInteger("cageSideOffset", this.cageSideOffset);
    compound.setInteger("cageDepthOffset", this.cageDepthOffset);
    compound.setInteger("cageHeightOffset", this.cageHeightOffset);
    compound.setInteger("cageSizeX", this.cageSizeX);
    compound.setInteger("cageSizeY", this.cageSizeY);
    compound.setInteger("cageSizeZ", this.cageSizeZ);
    int[] arr = new int[this.floors.size()];
    for(int i = 0; i < this.floors.size(); i++)
        arr[i] = this.floors.get(i);
    compound.setIntArray("floors", arr);
    NBTTagList floorDataTag = new NBTTagList();
    for(FloorData floorDatum : this.floorData)
        floorDataTag.appendTag(floorDatum.write());
    compound.setTag("floorData", floorDataTag);
    return compound;
}

public void read(NBTTagCompound compound){
    if(compound.hasKey("moving")){ // old version stuff
        this.isMoving = compound.getBoolean("moving");
        int size = compound.getInteger("size");
        if(this.isMoving){
            this.targetY = compound.getInteger("targetY");
            this.lastY = compound.getDouble("lastY");
            this.currentY = compound.getDouble("currentY");
            IBlockState[][][] blockStates = new IBlockState[size][1][size];
            BlockShape shape = BlockShape.empty();
            for(int x = 0; x < size; x++){
                for(int z = 0; z < size; z++){
                    IBlockState state = Block.getStateById(compound.getInteger("platform" + x + "," + z));
                    if(state.getBlock() != Blocks.AIR){
                        blockStates[x][0][z] = state;
                        shape = BlockShape.or(shape, BlockShape.create(state.getCollisionBoundingBox(this.level, this.getPos((int)this.currentY))));
                    }
                }
            }
            // TODO reduce the number of collision boxes
//                shape.optimize();
            this.cage = this.level.isRemote ?
                new ClientElevatorCage(size, 1, size, blockStates, new NBTTagCompound[size][1][size], new NBTTagCompound[size][1][size], new NBTTagCompound[size][1][size], shape.toBoxes()) :
                new ElevatorCage(size, 1, size, blockStates, new NBTTagCompound[size][1][size], new NBTTagCompound[size][1][size], new NBTTagCompound[size][1][size], shape.toBoxes());
        }
        this.targetSpeed = compound.getDouble("speed");
        this.speed = this.targetSpeed;
        this.cageSizeX = this.cageSizeZ = size;
        this.cageSizeY = 1;
    }else{
        this.isMoving = compound.getBoolean("isMoving");
        if(this.isMoving){
            this.targetY = compound.getInteger("targetY");
            this.lastY = compound.getDouble("lastY");
            this.currentY = compound.getDouble("currentY");
            this.cage = ElevatorCage.read(compound.getCompoundTag("cage"), this.level.isRemote);
        }
        this.targetSpeed = compound.getDouble("targetSpeed");
        this.speed = compound.getDouble("speed");
        this.cageSideOffset = compound.getInteger("cageSideOffset");
        this.cageDepthOffset = compound.getInteger("cageDepthOffset");
        this.cageHeightOffset = compound.getInteger("cageHeightOffset");
        this.cageSizeX = compound.getInteger("cageSizeX");
        this.cageSizeY = compound.getInteger("cageSizeY");
        this.cageSizeZ = compound.getInteger("cageSizeZ");
    }
    this.floors.clear();
    for(int y : compound.getIntArray("floors"))
        this.floors.add(y);
    this.floorData.clear();
    if(compound.hasKey("floorData", Constants.NBT.TAG_LIST)){
        NBTBase base = compound.getTag("floorData");
        if(base instanceof NBTTagList){
            NBTTagList floorDataTag = (NBTTagList)base;
            for(NBTBase tag : floorDataTag)
                this.floorData.add(FloorData.read((NBTTagCompound)tag));
        }
    }else{
        for(int i = 0; i < this.floors.size(); i++)
            this.floorData.add(new FloorData(null, EnumDyeColor.GRAY));
    }
}

/**
 * Writes the cabin size, offsets, and speed relative to the group's facing, to be stored in the controllers
 */
public NBTTagCompound writeSettings(){
    NBTTagCompound tag = new NBTTagCompound();
    tag.setInteger("cageWidth", this.getCageWidth());
    tag.setInteger("cageDepth", this.getCageDepth());
    tag.setInteger("cageHeight", this.cageSizeY);
    tag.setInteger("cageSideOffset", this.cageSideOffset);
    tag.setInteger("cageDepthOffset", this.cageDepthOffset);
    tag.setInteger("cageHeightOffset", this.cageHeightOffset);
    tag.setDouble("targetSpeed", this.targetSpeed);
    return tag;
}

public void readSettings(NBTTagCompound tag){
    if(this.isMoving)
        return;
    int width = Math.max(1, Math.min(MovingElevatorsConfig.maxCabinHorizontalSize.get(), tag.hasKey("cageWidth", Constants.NBT.TAG_INT) ? tag.getInteger("cageWidth") : this.getCageWidth()));
    int depth = Math.max(1, Math.min(MovingElevatorsConfig.maxCabinHorizontalSize.get(), tag.hasKey("cageDepth", Constants.NBT.TAG_INT) ? tag.getInteger("cageDepth") : this.getCageDepth()));
    if(this.facing.getAxis() == EnumFacing.Axis.X){
        this.cageSizeX = depth;
        this.cageSizeZ = width;
    }else{
        this.cageSizeX = width;
        this.cageSizeZ = depth;
    }
    this.cageSizeY = Math.max(1, Math.min(MovingElevatorsConfig.maxCabinVerticalSize.get(), tag.hasKey("cageHeight", Constants.NBT.TAG_INT) ? tag.getInteger("cageHeight") : this.cageSizeY));
    this.cageSideOffset = Math.max(this.getMinCageSideOffset(), Math.min(this.getMaxCageSideOffset(), tag.hasKey("cageSideOffset", Constants.NBT.TAG_INT) ? tag.getInteger("cageSideOffset") : this.cageSideOffset));
    this.cageDepthOffset = Math.max(0, Math.min(2, tag.hasKey("cageDepthOffset", Constants.NBT.TAG_INT) ? tag.getInteger("cageDepthOffset") : this.cageDepthOffset));
    this.cageHeightOffset = Math.max(-this.cageSizeY, Math.min(3, tag.hasKey("cageHeightOffset", Constants.NBT.TAG_INT) ? tag.getInteger("cageHeightOffset") : this.cageHeightOffset));
    this.targetSpeed = Math.max(0.1, Math.min(1, tag.hasKey("targetSpeed", Constants.NBT.TAG_DOUBLE) ? tag.getDouble("targetSpeed") : this.targetSpeed));
    this.shouldBeSynced = true;
}

/**
 * Converts settings written by {@link #writeSettings()} from one facing to another, optionally mirroring them
 */
public static NBTTagCompound transformSettings(NBTTagCompound tag, EnumFacing from, EnumFacing to, boolean mirror){
    NBTTagCompound settings = tag.copy();
    int width = tag.hasKey("cageWidth", Constants.NBT.TAG_INT) ? tag.getInteger("cageWidth") : 3;
    // The side offset is not symmetric for even widths, hence convert it through the cabin's lowest offset to the controller's right
    int rightOffset = tag.getInteger("cageSideOffset") - getCageSideOffsetBase(from, width);
    if(mirror)
        rightOffset = -rightOffset - width + 1;
    settings.setInteger("cageSideOffset", rightOffset + getCageSideOffsetBase(to, width));
    return settings;
}

private static int getCageSideOffsetBase(EnumFacing facing, int width){
    return facing == EnumFacing.SOUTH || facing == EnumFacing.WEST ? width / 2 : (width - 1) / 2;
}

private void updateControllerSettings(){
    NBTTagCompound settings = this.writeSettings();
    for(int y : this.floors){
        if(this.level.isBlockLoaded(this.getPos(y))){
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
    TileEntity entity = this.level.getTileEntity(this.getPos(y));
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
    if(!this.level.isRemote)
        MovingElevators.CHANNEL.sendToDimension(this.level, new PacketSyncElevatorMovement(this.x, this.z, this.facing, this.currentY, this.speed));
}

public void validateControllersExist(Chunk chunk){
    BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(this.x, 0, this.z);
    for(int floor = this.floors.size() - 1; floor >= 0; floor--){
        pos.setY(this.floors.get(floor));
        if(!(chunk.getTileEntity(pos, Chunk.EnumCreateEntityType.CHECK) instanceof ControllerBlockEntity))
            this.removeFloor(floor);
    }
}

private static class FloorData {

    public String name;
    public EnumDyeColor color;
    public boolean isCageAvailable;
    public int lastCageCheck = -1;

    public FloorData(String name, EnumDyeColor color, boolean isCageAvailable){
        this.name = name;
        this.color = color;
        this.isCageAvailable = isCageAvailable;
    }

    public FloorData(String name, EnumDyeColor color){
        this(name, color, false);
    }

    public NBTTagCompound write(){
        NBTTagCompound tag = new NBTTagCompound();
        if(this.name != null)
            tag.setString("name", this.name);
        tag.setInteger("color", this.color.getDyeDamage());
        tag.setBoolean("isCageAvailable", this.isCageAvailable);
        return tag;
    }

    public static FloorData read(NBTTagCompound tag){
        return new FloorData(
            tag.hasKey("name") ? tag.getString("name") : null,
            EnumDyeColor.byDyeDamage(tag.getInteger("color")),
            tag.hasKey("isCageAvailable") && tag.getBoolean("isCageAvailable")
        );
    }
}
}
