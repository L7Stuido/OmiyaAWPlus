package jp.omiyalab.omiyadoors.compat.create;

import com.simibubi.create.api.behaviour.interaction.MovingInteractionBehaviour;
import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.contraptions.Contraption;
import jp.omiyalab.omiyadoors.animation.DoorDefinition;
import jp.omiyalab.omiyadoors.block.ConfigurableDoorBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;

public final class MountedDoorInteraction extends MovingInteractionBehaviour {
    @Override
    public boolean handlePlayerInteraction(Player player, InteractionHand activeHand, BlockPos localPos,
                                           AbstractContraptionEntity contraptionEntity) {
        if (player != null && player.isShiftKeyDown()) return true;
        Contraption contraption = contraptionEntity.getContraption();
        StructureBlockInfo info = contraption.getBlocks().get(localPos);
        if (info == null) return false;
        CompoundTag nbt = info.nbt();
        DoorDefinition definition = DoorDefinition.load(nbt == null ? new CompoundTag() : nbt.getCompound("DoorDefinition"));
        if (!definition.activationMode().allowsManual()) return false;
        BlockState current = info.state();
        if (!current.hasProperty(ConfigurableDoorBlock.OPEN)) return false;
        setContraptionBlockData(contraptionEntity, localPos,
            new StructureBlockInfo(info.pos(), current.cycle(ConfigurableDoorBlock.OPEN), info.nbt()));
        contraption.invalidateColliders();
        return true;
    }
}
