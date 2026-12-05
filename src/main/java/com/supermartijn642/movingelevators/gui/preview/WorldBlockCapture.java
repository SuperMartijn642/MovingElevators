package com.supermartijn642.movingelevators.gui.preview;

import com.google.common.collect.Maps;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.Map;

/**
 * Created 25/12/2021 by SuperMartijn642
 */
public class WorldBlockCapture {

    private final World level;
    private final Map<BlockPos,BlockPos> blocks = Maps.newHashMap();

    public WorldBlockCapture(World level){
        this.level = level;
    }

    public void putBlock(BlockPos capturePos, BlockPos worldPos){
        this.blocks.put(capturePos, worldPos);
    }

    public BlockState getBlockState(BlockPos pos){
        BlockPos worldPos = this.blocks.get(pos);
        return worldPos == null ? Blocks.AIR.defaultBlockState() : this.level.getBlockState(worldPos);
    }

    public TileEntity getBlockEntity(BlockPos pos){
        BlockPos worldPos = this.blocks.get(pos);
        return worldPos == null ? null : this.level.getBlockEntity(worldPos);
    }

    public Iterable<BlockPos> getBlockLocations(){
        return this.blocks.keySet();
    }

    public BlockPos getWorldPos(BlockPos pos){
        return this.blocks.get(pos);
    }

    public AxisAlignedBB getBounds(){
        if(this.blocks.isEmpty())
            return new AxisAlignedBB(0, 0, 0, 0, 0, 0);
        AxisAlignedBB bounds = new AxisAlignedBB(this.blocks.keySet().stream().findFirst().get());
        for(BlockPos pos : this.blocks.keySet())
            bounds = bounds.minmax(new AxisAlignedBB(pos));
        return bounds;
    }

    @Deprecated
    public World getLevel(){
        return this.level;
    }
}
