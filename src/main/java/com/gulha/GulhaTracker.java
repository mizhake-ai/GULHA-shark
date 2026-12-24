package com.gulha;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** The last place each GULHA was seen alive, kept with the world: it lets the talisman find one that is far away or in an unloaded area. */
public class GulhaTracker extends SavedData {
    public record Spot(String dimension, double x, double y, double z) { }

    private final Map<UUID, Spot> spots = new HashMap<>();

    public static GulhaTracker get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(GulhaTracker::load, GulhaTracker::new, "gulha_tracker");
    }

    public void update(Gulha gulha) {
        String dim = gulha.level().dimension().location().toString();
        Spot old = spots.get(gulha.getUUID());
        Vec3 p = gulha.position();
        if (old == null || !old.dimension().equals(dim) || Math.abs(old.x() - p.x) + Math.abs(old.z() - p.z) > 2) {
            spots.put(gulha.getUUID(), new Spot(dim, p.x, p.y, p.z));
            setDirty();
        }
    }

    public void remove(UUID id) {
        if (spots.remove(id) != null) setDirty();
    }

    /** The closest known GULHA to a point, in the same dimension; null if none. */
    public Spot nearest(String dimension, double x, double z) {
        Spot best = null;
        double bestD = Double.MAX_VALUE;
        for (Spot s : spots.values()) {
            if (!s.dimension().equals(dimension)) continue;
            double d = (s.x() - x) * (s.x() - x) + (s.z() - z) * (s.z() - z);
            if (d < bestD) {
                best = s;
                bestD = d;
            }
        }
        return best;
    }

    public static GulhaTracker load(CompoundTag tag) {
        GulhaTracker t = new GulhaTracker();
        ListTag list = tag.getList("Spots", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag c = list.getCompound(i);
            t.spots.put(c.getUUID("Id"), new Spot(c.getString("Dim"), c.getDouble("X"), c.getDouble("Y"), c.getDouble("Z")));
        }
        return t;
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        ListTag list = new ListTag();
        for (Map.Entry<UUID, Spot> e : spots.entrySet()) {
            CompoundTag c = new CompoundTag();
            c.putUUID("Id", e.getKey());
            c.putString("Dim", e.getValue().dimension());
            c.putDouble("X", e.getValue().x());
            c.putDouble("Y", e.getValue().y());
            c.putDouble("Z", e.getValue().z());
            list.add(c);
        }
        tag.put("Spots", list);
        return tag;
    }
}
