package de.kreiscraft.modules.shatteredcrown;

import org.bukkit.Location;

/** Ground skim with separate 45-degree entry and exit, each 30 blocks forward and vertically. */
final class DivePath {
    private static final double REACH = 30;
    private final BreathLane lane;
    final Location groundStart;
    final Location groundEnd;
    final Location approachStart;
    final Location climbEnd;

    DivePath(BreathLane lane) {
        this.lane = lane;
        groundStart = ground(0);
        groundEnd = ground(1);
        approachStart = groundStart.clone().add(lane.eastWest ? -REACH : 0, REACH,
                lane.eastWest ? 0 : -REACH);
        climbEnd = groundEnd.clone().add(lane.eastWest ? REACH : 0, REACH,
                lane.eastWest ? 0 : REACH);
    }

    boolean fits(EncounterArena arena) {
        return arena.contains(approachStart) && arena.contains(groundStart)
                && arena.contains(groundEnd) && arena.contains(climbEnd);
    }

    Location ground(double progress) {
        double along = -lane.length / 2 + lane.length * progress;
        Location position = lane.point(along, 0);
        double groundY = position.getY();
        for (double across = -lane.width / 2; across <= lane.width / 2; across += 1) {
            groundY = Math.max(groundY, lane.point(along, across).getY());
        }
        position.setY(groundY + 2);
        return position;
    }
}
