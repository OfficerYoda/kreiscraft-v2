package de.kreiscraft.modules.shatteredcrown;

import java.util.ArrayList;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.entity.TextDisplay;

/** Immutable warned footprint; the same rectangle renders and damages, never follows a target. */
final class BreathLane {
    final Location center;
    final double length;
    final double width;
    final boolean eastWest;
    TextDisplay indicator;
    double age;
    AttackSurface surface;
    boolean active;
    private Location[] edgePoints;

    BreathLane(Location center, double length, double width, boolean eastWest) {
        this.center = center.clone();
        this.length = length;
        this.width = width;
        this.eastWest = eastWest;
    }

    boolean contains(Location location, double margin) {
        return center.getWorld().equals(location.getWorld())
                && (surface == null ? Math.abs(location.getY() - center.getY()) <= 3 : surface.containsHeight(location))
                && Math.abs(location.getX() - center.getX()) <= (eastWest ? length : width) / 2 + margin
                && Math.abs(location.getZ() - center.getZ()) <= (eastWest ? width : length) / 2 + margin;
    }

    Location point(double along, double across) {
        Location point = center.clone().add(eastWest ? along : across, 0, eastWest ? across : along);
        Location ground = surface == null ? null : surface.project(point);
        return ground == null ? point : ground;
    }

    Location[] edgePoints() {
        if (edgePoints != null) {
            return edgePoints;
        }
        int steps = (int) Math.ceil(length);
        List<Location> points = new ArrayList<>((steps + 1) * 2);
        double halfWidth = width / 2;
        for (int point = 0; point <= steps; point++) {
            double along = -length / 2 + point * length / steps;
            for (int side = -1; side <= 1; side += 2) {
                double across = side * halfWidth;
                Location raw = center.clone().add(eastWest ? along : across, 0, eastWest ? across : along);
                Location edge = surface == null ? raw : surface.project(raw);
                if (edge == null) {
                    continue; // Never invent a floating warning above a hole.
                }
                points.add(edge.add(0, 0.15, 0));
            }
        }
        edgePoints = points.toArray(Location[]::new);
        return edgePoints;
    }
}
