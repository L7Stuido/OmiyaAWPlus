package jp.omiyalab.omiyadoors.animation;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;

/** State owned by one placed vehicle. Animations interpolate from transition events on either side. */
public final class VehicleDoorState {
    public record Door(String id, int durationTicks, boolean pinch) {
        public Door {
            durationTicks = Math.clamp(durationTicks, 1, DoorDefinition.MAX_DURATION);
        }
    }

    public record Group(String id, List<String> doors, boolean manual, boolean inverted) {
        public Group {
            doors = List.copyOf(new LinkedHashSet<>(doors));
        }
    }

    @FunctionalInterface
    public interface Obstruction {
        boolean blocked(String door, double current, double next);
    }

    @FunctionalInterface
    public interface ActionListener {
        void changed(String door, long now, double progress, boolean opening, boolean paused, boolean playStart);
    }
    private ActionListener listener;
    public void listen(ActionListener listener) { this.listener = listener; }

    private enum Phase { CLOSED, OPENING, OPEN, CLOSING, BLOCKED }

    private static final class Motion {
        Phase phase = Phase.CLOSED;
        double from;
        long start;
        int duration;

        double at(double now) {
            double fraction = Math.max(0, now - start) / duration;
            return switch (phase) {
                case OPENING -> Math.min(1, from + fraction);
                case CLOSING -> Math.max(0, from - fraction);
                default -> from;
            };
        }

        boolean targetsOpen() {
            return phase == Phase.OPEN || phase == Phase.OPENING;
        }

        void change(Phase next, double position, long now) {
            phase = next;
            from = position;
            start = now;
        }
    }

    private final Map<String, Door> doors = new LinkedHashMap<>();
    private final Map<String, Group> groups = new LinkedHashMap<>();
    private final Map<String, Motion> motions = new HashMap<>();
    private final Map<String, Boolean> inputs = new HashMap<>();
    private final Set<String> active = new LinkedHashSet<>();
    private long poseRevision;

    public long poseRevision() { return poseRevision; }

    public VehicleDoorState(Collection<Door> doors, Collection<Group> groups) {
        for (var door : doors) {
            this.doors.put(door.id(), door);
            var motion = new Motion();
            motion.duration = door.durationTicks();
            motions.put(door.id(), motion);
        }
        for (var group : groups) this.groups.put(group.id(), group);
    }

    public boolean manual(String id, long now) {
        var motion = motions.get(id);
        if (motion == null) return false;
        for (var group : groups.values()) {
            if (group.doors().contains(id) && !group.manual()) return false;
        }
        return command(id, !motion.targetsOpen(), now, true);
    }

    /** A null level removes this source. A present false level is a connected low input. */
    public boolean input(String groupId, Boolean level, long now) {
        var changed = groups.get(groupId);
        if (changed == null || java.util.Objects.equals(inputs.get(groupId), level)) return false;
        if (level == null) inputs.remove(groupId);
        else inputs.put(groupId, level);
        for (String id : changed.doors()) applyInput(id, now, true);
        return true;
    }

    /** Reconnect a whole vehicle after placement without replaying transient targets or their sounds. */
    public boolean restoreInputs(Map<String, Boolean> connected, long now) {
        inputs.clear();
        inputs.putAll(connected);
        long before = poseRevision;
        for (String id : doors.keySet()) applyInput(id, now, false);
        return poseRevision != before;
    }

    private void applyInput(String id, long now, boolean notify) {
        boolean wired = false;
        boolean open = false;
        for (var group : groups.values()) {
            var raw = inputs.get(group.id());
            if (raw == null || !group.doors().contains(id)) continue;
            wired = true;
            open |= raw != group.inverted();
        }
        if (wired) command(id, open, now, notify);
    }

    public int closedSignal(String groupId) {
        var group = groups.get(groupId);
        if (group == null || group.doors().isEmpty()) return 0;
        for (String id : group.doors()) {
            var motion = motions.get(id);
            if (motion == null || motion.phase != Phase.CLOSED) return 0;
        }
        return 15;
    }

    public double progress(String id, double now) {
        var motion = motions.get(id);
        return motion == null ? 0 : motion.at(now);
    }

    public boolean closing(String id) {
        var motion = motions.get(id);
        return motion != null && (motion.phase == Phase.CLOSING || motion.phase == Phase.BLOCKED);
    }

    public boolean moving() {
        return !active.isEmpty();
    }

    private boolean command(String id, boolean open, long now, boolean notify) {
        var motion = motions.get(id);
        if (motion == null || motion.targetsOpen() == open) return false;
        double at = motion.at(now);
        Phase phase = open ? Phase.OPENING : Phase.CLOSING;
        if (open && at >= 1) phase = Phase.OPEN;
        if (!open && at <= 0) phase = Phase.CLOSED;
        motion.change(phase, at, now);
        poseRevision++;
        if (notify && listener != null) listener.changed(id, now, at, open, false, true);
        if (phase == Phase.CLOSED || phase == Phase.OPEN) active.remove(id);
        else active.add(id);
        return true;
    }

    /** Run only on the server. Stationary non-blocked doors never enter this loop. */
    public boolean tick(long now, Obstruction obstruction) {
        boolean changed = false;
        var iterator = active.iterator();
        while (iterator.hasNext()) {
            var id = iterator.next();
            var motion = motions.get(id);
            var phase = motion.phase;
            double current = motion.at(now);
            if ((phase == Phase.CLOSING || phase == Phase.BLOCKED) && doors.get(id).pinch()) {
                double previous = motion.at(now - 1);
                double next = phase == Phase.BLOCKED ? Math.max(0, current - 1.0 / motion.duration) : current;
                if (obstruction.blocked(id, previous, next)) {
                    if (phase != Phase.BLOCKED) {
                        motion.change(Phase.BLOCKED, previous, now);
                        if(listener!=null) listener.changed(id, now, previous, false, true, false);
                        changed = true;
                    }
                    continue;
                }
                if (phase == Phase.BLOCKED) {
                    motion.change(Phase.CLOSING, current, now);
                    if(listener!=null) listener.changed(id, now, current, false, false, false);
                    changed = true;
                    continue;
                }
            }
            if ((phase == Phase.OPENING && current >= 1) || (phase == Phase.CLOSING && current <= 0)) {
                motion.change(phase == Phase.OPENING ? Phase.OPEN : Phase.CLOSED, current, now);
                iterator.remove();
                changed = true;
            }
        }
        if (changed) poseRevision++;
        return changed;
    }

    /** Anchored samples let chunk reloads and pasted copies resume from their saved position. */
    public CompoundTag save(long now) {
        var tag = new CompoundTag();
        for (var entry : motions.entrySet()) {
            var motion = entry.getValue();
            if (motion.phase == Phase.CLOSED) continue;
            var data = new CompoundTag();
            data.putString("Phase", motion.phase.name());
            data.putDouble("Progress", motion.at(now));
            tag.put(entry.getKey(), data);
        }
        return tag;
    }

    public void restore(CompoundTag data, long now) {
        inputs.clear();
        applySnapshot(data,now,false);
    }

    /** A network snapshot can repeat a moving door while reporting a change to another door. */
    public boolean synchronize(CompoundTag data,long now) {
        return applySnapshot(data,now,true);
    }

    private boolean applySnapshot(CompoundTag data,long now,boolean live) {
        boolean changed=false;
        for (var entry : motions.entrySet()) {
            String id = entry.getKey();
            var motion = entry.getValue();
            var value = data.getCompound(id);
            double progress = value.getDouble("Progress");
            Phase phase;
            try {
                phase = Phase.valueOf(value.getString("Phase"));
            } catch (IllegalArgumentException ignored) {
                phase = Phase.CLOSED;
            }
            if (!Double.isFinite(progress)) phase = Phase.CLOSED;
            progress = switch (phase) {
                case OPEN -> 1;
                case CLOSED -> 0;
                default -> Math.clamp(progress, 0, 1);
            };
            if (live && phase==motion.phase) {
                double current=motion.at(now);
                // Always keep the local trajectory when a delayed sample is behind it.
                if (phase==Phase.OPENING && progress<=current+1e-9
                        || phase==Phase.CLOSING && progress>=current-1e-9
                        || progress==current) continue;
            }
            motion.change(phase, progress, now);
            changed=true;
            if (phase != Phase.OPEN && phase != Phase.CLOSED) active.add(id);
            else active.remove(id);
        }
        if (changed || !live) poseRevision++;
        return changed;
    }
}
