package com.supermartijn642.movingelevators.blocks;

import com.supermartijn642.movingelevators.MovingElevators;
import com.supermartijn642.movingelevators.elevator.ElevatorGroup;
import com.supermartijn642.movingelevators.elevator.ElevatorGroupCapability;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.Mirror;
import net.minecraft.util.Rotation;
import net.minecraftforge.common.util.Constants;

/**
 * Created 3/29/2020 by SuperMartijn642
 */
public class ControllerBlockEntity extends ElevatorInputBlockEntity {

    private boolean initialized = false;
    private EnumFacing facing;
    private String name;
    private EnumDyeColor color = EnumDyeColor.GRAY;
    private boolean showButtons = true;
    private NBTTagCompound groupSettings;

    public ControllerBlockEntity(){
        super(MovingElevators.elevator_tile);
    }

    @Override
    public void update(){
        super.update();
        if(!this.initialized){
            // Follow the block state when the block was rotated without the block entity, e.g. as part of a structure
            IBlockState state = this.world.getBlockState(this.pos);
            if(state.getBlock() instanceof ControllerBlock && state.getValue(ControllerBlock.FACING) != this.facing)
                this.rotateFacing(state.getValue(ControllerBlock.FACING));
            ElevatorGroupCapability.get(this.world).add(this);
            this.getGroup().updateFloorData(this, this.name, this.color);
            this.initialized = true;
        }
    }

    private void rotateFacing(EnumFacing facing){
        if(!this.world.isRemote && this.facing != null){
            if(this.groupSettings != null)
                this.groupSettings = ElevatorGroup.transformSettings(this.groupSettings, this.facing, facing, false);
            for(Rotation rotation : Rotation.values()){
                if(rotation.rotate(this.facing) == facing)
                    this.transformCamoState(Mirror.NONE, rotation);
            }
        }
        this.facing = facing;
        if(!this.world.isRemote)
            this.dataChanged();
    }

    @Override
    public void mirror(Mirror mirror){
        if(mirror == Mirror.NONE)
            return;
        // Mirror the stored facing, settings, and camouflage when placed as part of a mirrored structure
        if(this.facing != null){
            EnumFacing facing = mirror.toRotation(this.facing).rotate(this.facing);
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
            EnumFacing facing = rotation.rotate(this.facing);
            if(this.groupSettings != null)
                this.groupSettings = ElevatorGroup.transformSettings(this.groupSettings, this.facing, facing, false);
            this.facing = facing;
        }
        this.transformCamoState(Mirror.NONE, rotation);
    }

    @Override
    public EnumFacing getFacing(){
        if(this.facing == null)
            this.facing = this.world.getBlockState(this.pos).getValue(ControllerBlock.FACING);
        return this.facing;
    }

    @Override
    protected NBTTagCompound writeData(){
        NBTTagCompound compound = this.writeClientData();
        if(this.groupSettings != null)
            compound.setTag("groupSettings", this.groupSettings);
        return compound;
    }

    @Override
    protected NBTTagCompound writeClientData(){
        NBTTagCompound compound = super.writeData();
        compound.setBoolean("hasName", this.name != null);
        if(this.name != null)
            compound.setString("name", this.name);
        compound.setInteger("color", this.color.getMetadata());
        compound.setBoolean("showButtons", this.showButtons);
        if(this.facing != null)
            compound.setInteger("facing", this.facing.getHorizontalIndex());
        return compound;
    }

    @Override
    protected void readData(NBTTagCompound compound){
        super.readData(compound);
        if(compound.hasKey("hasName", Constants.NBT.TAG_BYTE))
            this.name = compound.getBoolean("hasName") ? compound.getString("name") : null;
        else if(compound.hasKey("name", Constants.NBT.TAG_STRING)){ // For older versions
            this.name = compound.getString("name");
        }else
            this.name = null;
        this.color = EnumDyeColor.byMetadata(compound.getInteger("color"));
        this.showButtons = !compound.hasKey("showButtons", Constants.NBT.TAG_BYTE) || compound.getBoolean("showButtons");
        this.facing = compound.hasKey("facing", Constants.NBT.TAG_INT) ? EnumFacing.getHorizontal(compound.getInteger("facing")) : null;
        this.groupSettings = compound.hasKey("groupSettings", Constants.NBT.TAG_COMPOUND) ? compound.getCompoundTag("groupSettings") : null;
    }

    public void onRemove(){
        if(!this.world.isRemote)
            ElevatorGroupCapability.get(this.world).remove(this);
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

    public void setDisplayLabelColor(EnumDyeColor color){
        this.color = color;
        this.dataChanged();
        if(this.hasGroup())
            this.getGroup().updateFloorData(this, this.name, this.color);
    }

    @Override
    public EnumDyeColor getDisplayLabelColor(){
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
    public NBTTagCompound getGroupSettings(){
        return this.groupSettings;
    }

    public void setGroupSettings(NBTTagCompound settings){
        if(!settings.equals(this.groupSettings)){
            this.groupSettings = settings;
            this.markDirty();
        }
    }

    @Override
    public ElevatorGroup getGroup(){
        return ElevatorGroupCapability.get(this.world).getGroup(this);
    }

    @Override
    public boolean hasGroup(){
        return this.initialized && ElevatorGroupCapability.get(this.world).getGroup(this) != null;
    }

    @Override
    public int getFloorLevel(){
        return this.pos.getY();
    }

    public boolean canPlayerEdit(EntityPlayer player){
        return player.world == this.world
            && player.getDistanceSq(this.pos.getX() + 0.5, this.pos.getY() + 0.5, this.pos.getZ() + 0.5) <= 64
            && player.isAllowEdit()
            && this.world.isBlockModifiable(player, this.pos)
            && this.hasGroup();
    }
}
