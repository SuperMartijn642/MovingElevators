package com.supermartijn642.movingelevators.blocks;

import com.google.gson.JsonParseException;
import com.supermartijn642.movingelevators.MovingElevators;
import com.supermartijn642.movingelevators.elevator.ElevatorGroup;
import com.supermartijn642.movingelevators.elevator.ElevatorGroupCapability;
import net.minecraft.block.BlockState;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.DyeColor;
import net.minecraft.nbt.CompoundNBT;
import net.minecraft.util.Direction;
import net.minecraft.util.Mirror;
import net.minecraft.util.Rotation;
import net.minecraft.util.text.ITextComponent;
import net.minecraftforge.common.util.Constants;

/**
 * Created 3/29/2020 by SuperMartijn642
 */
public class ControllerBlockEntity extends ElevatorInputBlockEntity {

    private boolean initialized = false;
    private Direction facing;
    private String name;
    private DyeColor color = DyeColor.GRAY;
    private boolean showButtons = true;
    private CompoundNBT groupSettings;

    public ControllerBlockEntity(){
        super(MovingElevators.elevator_tile);
    }

    @Override
    public void update(){
        super.update();
        if(!this.initialized){
            // Follow the block state when the block was rotated without the block entity, e.g. as part of a structure
            BlockState state = this.level.getBlockState(this.worldPosition);
            if(state.getBlock() instanceof ControllerBlock && state.getValue(ControllerBlock.FACING) != this.facing)
                this.rotateFacing(state.getValue(ControllerBlock.FACING));
            ElevatorGroupCapability.get(this.level).add(this);
            this.getGroup().updateFloorData(this, this.name, this.color);
            this.initialized = true;
        }
    }

    private void rotateFacing(Direction facing){
        if(!this.level.isClientSide && this.facing != null){
            if(this.groupSettings != null)
                this.groupSettings = ElevatorGroup.transformSettings(this.groupSettings, this.facing, facing, false);
            for(Rotation rotation : Rotation.values()){
                if(rotation.rotate(this.facing) == facing)
                    this.transformCamoState(Mirror.NONE, rotation);
            }
        }
        this.facing = facing;
        if(!this.level.isClientSide)
            this.dataChanged();
    }

    @Override
    public void mirror(Mirror mirror){
        if(mirror == Mirror.NONE)
            return;
        // Mirror the stored facing, settings, and camouflage when placed as part of a mirrored structure
        if(this.facing != null){
            Direction facing = mirror.getRotation(this.facing).rotate(this.facing);
            if(this.groupSettings != null)
                this.groupSettings = ElevatorGroup.transformSettings(this.groupSettings, this.facing, facing, true);
            this.facing = facing;
        }
        this.transformCamoState(mirror, Rotation.NONE);
    }

    @Override
    public void rotate(Rotation rotation){
        if(rotation == Rotation.NONE)
            return;
        if(this.facing != null){
            Direction facing = rotation.rotate(this.facing);
            if(this.groupSettings != null)
                this.groupSettings = ElevatorGroup.transformSettings(this.groupSettings, this.facing, facing, false);
            this.facing = facing;
        }
        this.transformCamoState(Mirror.NONE, rotation);
    }

    @Override
    public Direction getFacing(){
        if(this.facing == null)
            this.facing = this.level.getBlockState(this.worldPosition).getValue(ControllerBlock.FACING);
        return this.facing;
    }

    @Override
    protected CompoundNBT writeData(){
        CompoundNBT compound = this.writeClientData();
        if(this.groupSettings != null)
            compound.put("groupSettings", this.groupSettings);
        return compound;
    }

    @Override
    protected CompoundNBT writeClientData(){
        CompoundNBT compound = super.writeData();
        compound.putBoolean("hasName", this.name != null);
        if(this.name != null)
            compound.putString("name", this.name);
        compound.putInt("color", this.color.getId());
        compound.putBoolean("showButtons", this.showButtons);
        if(this.facing != null)
            compound.putInt("facing", this.facing.get2DDataValue());
        return compound;
    }

    @Override
    protected void readData(CompoundNBT compound){
        super.readData(compound);
        if(compound.contains("hasName", Constants.NBT.TAG_BYTE))
            this.name = compound.getBoolean("hasName") ? compound.getString("name") : null;
        else if(compound.contains("name")){ // For older versions
            try{
                this.name = ITextComponent.Serializer.fromJson(compound.getString("name")).getString(Integer.MAX_VALUE);
            }catch(JsonParseException ignore){
                this.name = compound.getString("name");
            }
        }else
            this.name = null;
        this.color = DyeColor.byId(compound.getInt("color"));
        this.showButtons = !compound.contains("showButtons", Constants.NBT.TAG_BYTE) || compound.getBoolean("showButtons");
        this.facing = compound.contains("facing", Constants.NBT.TAG_INT) ? Direction.from2DDataValue(compound.getInt("facing")) : null;
        this.groupSettings = compound.contains("groupSettings", Constants.NBT.TAG_COMPOUND) ? compound.getCompound("groupSettings") : null;
    }

    public void onRemove(){
        if(!this.level.isClientSide)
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
    public CompoundNBT getGroupSettings(){
        return this.groupSettings;
    }

    public void setGroupSettings(CompoundNBT settings){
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

    public boolean canPlayerEdit(PlayerEntity player){
        return player.level == this.level
            && player.distanceToSqr(this.worldPosition.getX() + 0.5, this.worldPosition.getY() + 0.5, this.worldPosition.getZ() + 0.5) <= 64
            && player.mayBuild()
            && this.level.mayInteract(player, this.worldPosition)
            && this.hasGroup();
    }
}
