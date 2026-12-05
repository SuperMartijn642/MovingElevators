package com.supermartijn642.movingelevators.blocks;

import com.supermartijn642.movingelevators.MovingElevators;
import com.supermartijn642.movingelevators.elevator.ElevatorCabinLevel;
import com.supermartijn642.movingelevators.elevator.ElevatorGroup;
import com.supermartijn642.movingelevators.elevator.ElevatorGroupCapability;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

/**
 * Created 5/5/2020 by SuperMartijn642
 */
public class RemoteControllerBlockEntity extends ElevatorInputBlockEntity {

    private Direction facing = Direction.NORTH;
    private BlockPos controllerPos = BlockPos.ZERO;
    private Direction controllerFacing = null;
    private boolean isInCabin = false;
    private int cabinFloorIndex = -1;
    private int groupCheckCounter = 2;
    private ElevatorGroup lastGroup;

    public RemoteControllerBlockEntity(BlockPos pos, BlockState state){
        super(MovingElevators.button_tile, pos, state);
    }

    @Override
    public void update(){
        super.update();
        this.groupCheckCounter--;
        if(this.groupCheckCounter <= 0){
            // Update missing data when a remote elevator panel was placed in an older version
            if(this.controllerFacing == null && this.controllerPos != null){
                ControllerBlockEntity controller = this.getController();
                if(controller != null)
                    this.controllerFacing = controller.getFacing();
            }

            // Update comparator output if the remote group changed
            ElevatorGroup group = this.getGroup();
            if(group != this.lastGroup){
                this.level.updateNeighbourForOutputSignal(this.worldPosition, this.getBlockState().getBlock());
                if(group != null)
                    group.addComparatorListener(this.getFloorLevel(), this.worldPosition);
                this.lastGroup = group;
            }

            this.calculateInCabin();
            this.groupCheckCounter = 40;
        }
    }

    public void setValues(Direction facing, BlockPos controllerPos, Direction controllerFacing){
        this.facing = facing;
        this.controllerPos = controllerPos;
        this.controllerFacing = controllerFacing;
        this.dataChanged();
    }

    private void calculateInCabin(){
        if(this.hasGroup()){
            ElevatorGroup group = this.getGroup();
            for(int floor = 0; floor < group.getFloorCount(); floor++){
                int y = group.getFloorYLevel(floor);
                BlockPos min = group.getCageAnchorBlockPos(y);
                if(this.worldPosition.getX() >= min.getX() && this.worldPosition.getX() < min.getX() + group.getCageSizeX()
                    && this.worldPosition.getY() >= min.getY() && this.worldPosition.getY() < min.getY() + group.getCageSizeY()
                    && this.worldPosition.getZ() >= min.getZ() && this.worldPosition.getZ() < min.getZ() + group.getCageSizeZ()){
                    this.isInCabin = true;
                    this.cabinFloorIndex = floor;
                    return;
                }
            }
        }
        this.isInCabin = false;
    }

    @Override
    protected void writeData(ValueOutput output){
        super.writeData(output);
        output.putInt("facing", this.facing.get3DDataValue());
        output.putInt("controllerX", this.controllerPos.getX());
        output.putInt("controllerY", this.controllerPos.getY());
        output.putInt("controllerZ", this.controllerPos.getZ());
        if(this.controllerFacing != null)
            output.putInt("controllerFacing", this.controllerFacing.get2DDataValue());
        this.groupCheckCounter = 2;
    }

    @Override
    protected void readData(ValueInput input){
        super.readData(input);
        this.facing = input.getInt("facing").map(Direction::from3DDataValue).orElse(Direction.NORTH);
        this.controllerPos = new BlockPos(input.getIntOr("controllerX", 0), input.getIntOr("controllerY", 0), input.getIntOr("controllerZ", 0));
        this.controllerFacing = input.getInt("controllerFacing").map(Direction::from2DDataValue).orElse(null);
        this.isInCabin = false;
    }

    @Override
    public Direction getFacing(){
        return this.facing;
    }

    public ControllerBlockEntity getController(){
        if(this.level == null || this.controllerPos == null || !this.level.isLoaded(this.controllerPos))
            return null;
        BlockEntity entity = this.level.getBlockEntity(this.controllerPos);
        return entity instanceof ControllerBlockEntity ? (ControllerBlockEntity)entity : null;
    }

    @Override
    public boolean hasGroup(){
        return this.getGroup() != null;
    }

    @Override
    public ElevatorGroup getGroup(){
        if(this.level == null || this.controllerPos == null || this.controllerFacing == null)
            return null;
        ElevatorGroup group;
        if(this.level instanceof ElevatorCabinLevel)
            group = ((ElevatorCabinLevel)this.level).getElevatorGroup();
        else{
            ElevatorGroupCapability capability = ElevatorGroupCapability.get(this.level);
            group = capability == null ? null : capability.get(this.controllerPos.getX(), this.controllerPos.getZ(), this.controllerFacing);
        }
        return group != null && group.hasControllerAt(this.controllerPos.getY()) ? group : null;
    }

    @Override
    public String getFloorName(){
        ControllerBlockEntity controller = this.getController();
        return controller == null ? null : controller.getFloorName();
    }

    @Override
    public DyeColor getDisplayLabelColor(){
        ControllerBlockEntity controller = this.getController();
        return controller == null ? null : controller.getDisplayLabelColor();
    }

    @Override
    public int getFloorLevel(){
        if(this.level instanceof ElevatorCabinLevel && this.hasGroup()){
            ElevatorGroup group = this.getGroup();
            return group.getFloorYLevel(group.getClosestFloorNumber(this.worldPosition.getY()));
        }
        if(this.isInCabin && this.hasGroup()){
            ElevatorGroup group = this.getGroup();
            if(this.cabinFloorIndex >= 0 && this.cabinFloorIndex < group.getFloorCount())
                return group.getFloorYLevel(this.cabinFloorIndex);
        }
        return this.controllerPos.getY();
    }

    public BlockPos getControllerPos(){
        return this.controllerPos;
    }

    @Override
    public void setRemoved(){
        ElevatorGroup group = this.getGroup();
        if(group != null)
            group.removeComparatorListener(this.worldPosition);
        super.setRemoved();
    }
}
