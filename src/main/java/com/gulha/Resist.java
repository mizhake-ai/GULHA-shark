package com.gulha;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.Tags;
import net.minecraftforge.registries.ForgeRegistries;

/** How many of his blows each kind of block takes before it gives way. */
public final class Resist {
    public static final int UNBREAKABLE = -1;

    /** Natural ground: he walks over it, and only digs it when he is trapped. */
    public static boolean terrain(BlockState s) {
        return s.is(BlockTags.DIRT) || s.is(BlockTags.SAND) || s.is(BlockTags.BASE_STONE_OVERWORLD)
                || s.is(BlockTags.BASE_STONE_NETHER) || s.is(Tags.Blocks.GRAVEL) || s.is(Tags.Blocks.ORES)
                || s.is(Tags.Blocks.STONE) || s.is(BlockTags.SNOW) || s.is(BlockTags.ICE);
    }

    private static String id(BlockState s) {
        var key = ForgeRegistries.BLOCKS.getKey(s.getBlock());
        return key == null ? "" : key.getPath();
    }

    public static int hits(BlockState s, Level level, BlockPos pos) {
        float hardness = s.getDestroySpeed(level, pos);
        if (hardness < 0) return UNBREAKABLE;
        String id = id(s);
        // Wood, straw, wool, glass, leaves, crops and loose earth give way at the first blow.
        if (hardness <= 0.8F || s.is(BlockTags.LEAVES) || s.is(BlockTags.MINEABLE_WITH_AXE)
                || s.is(BlockTags.MINEABLE_WITH_HOE) || s.is(BlockTags.MINEABLE_WITH_SHOVEL) || s.is(BlockTags.WOOL)
                || id.contains("glass") || id.contains("pane") || id.contains("hay") || id.contains("bamboo")) {
            return 1;
        }
        if (hardness >= 25) return 14;
        // Metal and gem blocks.
        if (hardness >= 5) return 10;
        // Fired and worked stone is tougher than the raw rock.
        if (id.contains("brick") || id.contains("terracotta") || id.contains("concrete") || id.contains("polished")
                || id.contains("smooth") || id.contains("cut_") || id.contains("chiseled") || id.contains("prismarine")
                || id.contains("blackstone") || id.contains("purpur")) {
            return 4;
        }
        return 3;
    }

    private Resist() { }
}
