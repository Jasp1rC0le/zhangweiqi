package com.campusai.teaching;

import java.awt.geom.Line2D;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
final class NightRollCallBoundary {
    static final String SCHOOL_CODE = "TSGUAS";
    static final int MAX_ACCURACY_METERS = 50;
    private static final double METERS_PER_DEGREE = Math.PI * 6_371_008.8 / 180;
    private final List<Point> points;

    NightRollCallBoundary(@Value("${app.teaching.night-roll-call.boundary:}") String boundary) {
        points = boundary.isBlank() ? List.of() : parse(boundary);
    }

    boolean configured() { return !points.isEmpty(); }

    boolean enabledFor(JdbcTemplate db, long school) {
        return configured() && Boolean.TRUE.equals(db.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM schools WHERE id=? AND code=? AND status=1)",
                Boolean.class, school, SCHOOL_CODE));
    }

    void requireInside(Double latitude, Double longitude, Double accuracy) {
        if (!validCoordinate(latitude, 90) || !validCoordinate(longitude, 180)
                || !validCoordinate(accuracy, MAX_ACCURACY_METERS) || accuracy <= 0) {
            throw outside("位置精度不足，请到校内开阔处重新定位");
        }
        boolean inside = false;
        double nearest = Double.POSITIVE_INFINITY;
        // Project around the fix so edge distances are in metres at this latitude.
        double eastScale = METERS_PER_DEGREE * Math.cos(Math.toRadians(latitude));
        for (int i = 0; i < points.size(); i++) {
            Point a = points.get(i), b = points.get((i + 1) % points.size());
            double ax = (a.longitude - longitude) * eastScale;
            double ay = (a.latitude - latitude) * METERS_PER_DEGREE;
            double bx = (b.longitude - longitude) * eastScale;
            double by = (b.latitude - latitude) * METERS_PER_DEGREE;
            if ((ay > 0) != (by > 0) && ax + (bx - ax) * (-ay) / (by - ay) > 0) inside = !inside;
            nearest = Math.min(nearest, Line2D.ptSegDistSq(ax, ay, bx, by, 0, 0));
        }
        if (nearest <= accuracy * accuracy) throw outside("位置靠近校界，无法确认在校内，请到校内开阔处重试");
        if (!inside) throw outside("当前位置在校园范围外，回到校内后可以重新打卡");
    }

    private static List<Point> parse(String config) {
        try {
            List<Point> polygon = new ArrayList<>();
            for (String vertex : config.strip().split(";", -1)) {
                String[] pair = vertex.strip().split(",", -1);
                if (pair.length != 2) throw new IllegalArgumentException();
                double lat = Double.parseDouble(pair[0]), lng = Double.parseDouble(pair[1]);
                if (!validCoordinate(lat, 90) || !validCoordinate(lng, 180)) throw new IllegalArgumentException();
                polygon.add(new Point(lat, lng));
            }
            int size = polygon.size();
            if (size > 1 && polygon.get(0).equals(polygon.get(size - 1))) polygon.remove(--size);
            if (size < 3 || size > 128 || new HashSet<>(polygon).size() != size) throw new IllegalArgumentException();
            Point origin = polygon.get(0);
            double area = 0;
            for (int i = 0; i < size; i++) {
                Point a = polygon.get(i), b = polygon.get((i + 1) % size);
                area += (a.longitude - origin.longitude) * (b.latitude - origin.latitude)
                        - (b.longitude - origin.longitude) * (a.latitude - origin.latitude);
                for (int j = i + 2; j < size && (i != 0 || j != size - 1); j++) {
                    Point c = polygon.get(j), d = polygon.get((j + 1) % size);
                    if (Line2D.linesIntersect(a.longitude, a.latitude, b.longitude, b.latitude,
                            c.longitude, c.latitude, d.longitude, d.latitude)) throw new IllegalArgumentException();
                }
            }
            if (area == 0) throw new IllegalArgumentException();
            return List.copyOf(polygon);
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("晚点名校界须为不自交的 WGS84 多边形，按纬度,经度顺序配置");
        }
    }

    private static boolean validCoordinate(Double number, double limit) {
        return number != null && Double.isFinite(number) && Math.abs(number) <= limit;
    }

    private static ResponseStatusException outside(String message) {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, message);
    }

    private record Point(double latitude, double longitude) {}
}
