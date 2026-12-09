package com.supermartijn642.movingelevators.blocks;

import com.supermartijn642.movingelevators.MovingElevators;
import com.supermartijn642.movingelevators.elevator.ElevatorGroup;
import com.supermartijn642.movingelevators.elevator.ElevatorGroupCapability;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

/**
 * Created 3/29/2020 by SuperMartijn642
 */
public class ControllerBlockEntity extends ElevatorInputBlockEntity {

    /**
     * The mirror of the structure template which is currently being placed
     */
    private static final ThreadLocal<Mirror> STRUCTURE_MIRROR = new ThreadLocal<>();

    public static void setStructureMirror(Mirror mirror){
        STRUCTURE_MIRROR.set(mirror);
    }

    private boolean initialized = false;
    private Direction facing;
    private String name;
    private DyeColor color = DyeColor.GRAY;
    private boolean showButtons = true;
    private CompoundTag groupSettings;

    public ControllerBlockEntity(BlockPos pos, BlockState state){
        super(MovingElevators.elevator_tile, pos, state);
        this.facing = state.hasProperty(ControllerBlock.FACING) ? state.getValue(ControllerBlock.FACING) : null;
    }

    @Override
    public void update(){
        super.update();
        if(!this.initialized){
            // Follow the block state when the block was rotated without the block entity, e.g. as part of a structure
            BlockState state = this.getBlockState();
            if(state.hasProperty(ControllerBlock.FACING) && state.getValue(ControllerBlock.FACING) != this.facing)
                this.rotateFacing(state.getValue(ControllerBlock.FACING));
            ElevatorGroupCapability.get(this.level).add(this);
            this.getGroup().updateFloorData(this, this.name, this.color);
            this.initialized = true;
        }
    }

    private void rotateFacing(Direction facing){
        if(!this.level.isClientSide() && this.facing != null){
            if(this.groupSettings != null)
                this.groupSettings = ElevatorGroup.transformSettings(this.groupSettings, this.facing, facing, false);
            for(Rotation rotation : Rotation.values()){
                if(rotation.rotate(this.facing) == facing)
                    this.transformCamoState(Mirror.NONE, rotation);
            }
        }
        this.facing = facing;
        if(!this.level.isClientSide())
            this.dataChanged();
    }

    @Override
    public Direction getFacing(){
        if(this.facing == null)
            this.facing = this.level.getBlockState(this.worldPosition).getValue(ControllerBlock.FACING);
        return this.facing;
    }

    @Override
    protected void writeData(ValueOutput output){
        this.writeClientData(output);
        if(this.groupSettings != null)
            output.store("groupSettings", CompoundTag.CODEC, this.groupSettings);
    }

    @Override
    protected void writeClientData(ValueOutput output){
        super.writeData(output);
        if(this.name != null)
            output.putString("name", this.name);
        output.putInt("color", this.color.getId());
        output.putBoolean("showButtons", this.showButtons);
        if(this.facing != null)
            output.putInt("facing", this.facing.get2DDataValue());
    }

    @Override
    protected void readData(ValueInput input){
        super.readData(input);
        this.name = input.getStringOr("name", null);
        this.color = input.getInt("color").map(DyeColor::byId).orElse(DyeColor.GRAY);
        this.showButtons = input.getBooleanOr("showButtons", true);
        this.facing = input.getInt("facing").map(Direction::from2DDataValue).orElse(null);
        this.groupSettings = input.read("groupSettings", CompoundTag.CODEC).orElse(null);

        // Mirror the stored facing, settings, and camouflage when placed as part of a mirrored structure
        Mirror mirror = STRUCTURE_MIRROR.get();
        if(mirror != null && mirror != Mirror.NONE){
            if(this.facing != null){
                Direction facing = mirror.mirror(this.facing);
                if(this.groupSettings != null)
                    this.groupSettings = ElevatorGroup.transformSettings(this.groupSettings, this.facing, facing, true);
                this.facing = facing;
            }
            this.transformCamoState(mirror, Rotation.NONE);
        }
    }

    @Override
    public void preRemoveSideEffects(BlockPos pos, BlockState state){
        if(!this.level.isClientSide())
            ElevatorGroupCapability.get(this.level).remove(this);
    }

    @Override
    public String getFloorName(){
        return this.name;
    }

    public void setFloorName(String name){
        this.name = name;
        this.dataChanged();
        if(this.hasGroup())
            this.getGroup().updateFloorData(this, this.name, this.color);
    }

    public void setDisplayLabelColor(DyeColor color){
        this.color = color;
        this.dataChanged();
        if(this.hasGroup())
            this.getGroup().updateFloorData(this, this.name, this.color);
    }

    @Override
    public DyeColor getDisplayLabelColor(){
        return this.color;
    }

    public boolean shouldShowButtons(){
        return this.showButtons;
    }

    public void toggleShowButtons(){
        this.showButtons = !this.showButtons;
        this.dataChanged();
    }

    /**
     * @return a copy of the group's settings, or {@code null} if the controller has no copy yet
     */
    public CompoundTag getGroupSettings(){
        return this.groupSettings;
    }

    public void setGroupSettings(CompoundTag settings){
        if(!settings.equals(this.groupSettings)){
            this.groupSettings = settings;
            this.setChanged();
        }
    }

    @Override
    public ElevatorGroup getGroup(){
        return ElevatorGroupCapability.get(this.level).getGroup(this);
    }

    @Override
    public boolean hasGroup(){
        return this.initialized && ElevatorGroupCapability.get(this.level).getGroup(this) != null;
    }

    @Override
    public int getFloorLevel(){
        return this.worldPosition.getY();
    }

    public boolean canPlayerEdit(Player player){
        return player.level() == this.level
            && player.isWithinBlockInteractionRange(this.worldPosition, 1.0)
            && player.mayBuild()
            && this.level.mayInteract(player, this.worldPosition)
            && this.hasGroup();
    }
}
