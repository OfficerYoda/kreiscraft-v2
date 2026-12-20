package de.kreiscraft.modules.shatteredcrown;

import org.bukkit.Location;
import org.bukkit.entity.TextDisplay;

/** One fixed circle or sector; rendering and damage share the footprint. */
final class HuntArea {
    final Location center;
    final double radius;
    final double direction;
    final double halfAngle;
    TextDisplay indicator;
    double age;
    AttackSurface surface;
    private Location[] ringPoints;

    HuntArea(Location center, double radius) {
        this(center, radius, 0, 360);
    }

    HuntArea(Location center, double radius, double yaw, double angle) {
        this.center = center.clone();
        this.center.setY(center.getBlockY());
        this.radius = radius;
        this.direction = Math.toRadians(yaw + 90);
        this.halfAngle = Math.toRadians(angle / 2);
    }

    boolean contains(Location location, double margin) {
        double dx = location.getX() - center.getX();
        double dz = location.getZ() - center.getZ();
        return center.getWorld().equals(location.getWorld())
                && (surface == null ? Math.abs(location.getY() - center.getY()) <= 3 : surface.containsHeight(location))
                && dx * dx + dz * dz <= Math.pow(radius + margin, 2) + 1e-9
                && (halfAngle == Math.PI || Math.hypot(dx, dz) <= margin
                        || Math.abs(Math.atan2(Math.sin(Math.atan2(dz, dx) - direction),
                                Math.cos(Math.atan2(dz, dx) - direction))) <= halfAngle
                                        + Math.asin(Math.min(1, margin / Math.hypot(dx, dz))) + 1e-9);
    }

    Location point(double angle, double distance) {
        Location point = center.clone().add(Math.cos(angle) * distance, 0, Math.sin(angle) * distance);
        Location ground = surface == null ? null : surface.project(point);
        return ground == null ? point : ground;
    }

    Location[] ringPoints() {
        if (ringPoints != null) {
            return ringPoints;
        }
        Location[] points = new Location[halfAngle == Math.PI ? 32 : 32 + 18];
        int index = 0;
        for (int point = 0; point < 32; point++) {
            double angle = direction - halfAngle + point * halfAngle * 2 / 31;
            points[index++] = point(angle, radius).add(0, 0.15, 0);
        }
        if (halfAngle != Math.PI) {
            for (int point = 0; point <= 8; point++) {
                double distance = radius * point / 8;
                points[index++] = point(direction - halfAngle, distance).add(0, 0.15, 0);
                points[index++] = point(direction + halfAngle, distance).add(0, 0.15, 0);
            }
        }
        ringPoints = points;
        return ringPoints;
    }

    /** Full Smash damage through half the radius, then linear falloff to half damage at the edge. */
    double smashDamageScale(Location location) {
        if (!contains(location, 0)) {
            return 0;
        }
        double distance = Math.hypot(location.getX() - center.getX(), location.getZ() - center.getZ());
        return Math.min(1, Math.max(0.5, 1.5 - distance / radius));
    }
}
