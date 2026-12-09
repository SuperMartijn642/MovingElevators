package com.supermartijn642.movingelevators.elevator;

import com.supermartijn642.core.ClientUtils;
import com.supermartijn642.core.registry.Registries;
import com.supermartijn642.movingelevators.MovingElevators;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.AABB;

import java.util.List;

/**
 * Created 23/04/2023 by SuperMartijn642
 */
public class ClientElevatorCage extends ElevatorCage {

    private static ClientElevatorCabinLevel level;

    public static BlockAndTintGetter getFakeLevel(){
        return level;
    }

    private BlockPos renderPos = null;
    public final BlockEntity[][][] blockEntities;

    public ClientElevatorCage(int xSize, int ySize, int zSize, BlockState[][][] states, CompoundTag[][][] blockEntityData, CompoundTag[][][] clientBlockEntityData, Tag[][][] blockEntityStacks, List<AABB> collisionBoxes){
        super(xSize, ySize, zSize, states, blockEntityData, clientBlockEntityData, blockEntityStacks, collisionBoxes);
        this.blockEntities = new BlockEntity[xSize][ySize][zSize];
    }

    public void loadRenderInfo(BlockPos renderPos, ElevatorGroup group){
        if(level == null)
            level = new ClientElevatorCabinLevel(ClientUtils.getWorld());
        level.setCabinAndPos(ClientUtils.getWorld(), this, group, renderPos);
        if(renderPos.equals(this.renderPos))
            return;

        this.renderPos = renderPos;
        for(int x = 0; x < this.xSize; x++){
            for(int y = 0; y < this.ySize; y++){
                for(int z = 0; z < this.zSize; z++){
                    this.blockEntities[x][y][z] = null;
                    if(this.blockStates[x][y][z] == null || this.clientBlockEntityData[x][y][z] == null)
                        continue;

                    CompoundTag entityData = this.clientBlockEntityData[x][y][z];
                    String identifier = entityData.getStringOr("id", null);
                    if(identifier == null)
                        continue;
                    BlockEntityType<?> entityType = Registries.BLOCK_ENTITY_TYPES.getValue(Identifier.parse(identifier));
                    if(entityType != null){
                        BlockState state = this.blockStates[x][y][z];
                        BlockPos pos = new BlockPos(renderPos.getX() + x, renderPos.getY() + y, renderPos.getZ() + z);
                        BlockEntity entity = entityType.create(pos, state);
                        if(entity != null){
                            try(ProblemReporter.ScopedCollector scopedCollector = new ProblemReporter.ScopedCollector(entity.problemPath(), MovingElevators.LOGGER)){
                                entity.loadWithComponents(TagValueInput.create(scopedCollector, group.level.registryAccess(), entityData));
                            }
                            entity.setLevel(level);
                            this.blockEntities[x][y][z] = entity;
                        }
                    }
                }
            }
        }
    }
}
