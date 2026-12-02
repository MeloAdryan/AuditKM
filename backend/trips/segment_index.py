from heapq import heappop, heappush
from itertools import count
from math import cos, hypot, radians

from .geofence import EARTH_RADIUS_M


class SegmentIndex:
    def __init__(self, segments, distance_function):
        self.segments = segments
        self.distance = distance_function
        self.root = self._build(list(segments)) if segments else None

    def _build(self, segments):
        coordinates = [point for segment in segments for point in segment]
        longitudes = [float(p["longitude"]) for p in coordinates]
        latitudes = [float(p["latitude"]) for p in coordinates]
        bounds = min(longitudes), min(latitudes), max(longitudes), max(latitudes)
        node = {
            "bounds": bounds,
            "max_accuracy": max(float(p["accuracy_m"]) for p in coordinates),
        }
        if len(segments) <= 16:
            node["segments"] = segments
        else:
            axis = "longitude" if bounds[2] - bounds[0] >= bounds[3] - bounds[1] else "latitude"
            ordered = sorted(segments, key=lambda segment: sum(float(p[axis]) for p in segment))
            middle = len(ordered) // 2
            node["children"] = self._build(ordered[:middle]), self._build(ordered[middle:])
        return node

    def _lower_bound(self, point, node):
        west, south, east, north = node["bounds"]
        lat, lon = float(point["latitude"]), float(point["longitude"])
        dx = max(west - lon, 0, lon - east)
        dy = max(south - lat, 0, lat - north)
        # A mesma projecao local usada por distance_to_segment.
        return max(0, EARTH_RADIUS_M * hypot(radians(dx) * cos(radians(lat)), radians(dy)) - 0.000001)

    def scores(self, point):
        nearest = minimum = maximum = float("inf")
        accuracy = float(point["accuracy_m"])

        def evaluate(segments):
            nonlocal nearest, minimum, maximum
            for start, end in segments:
                distance = self.distance(point, start, end)
                margin = accuracy + max(float(start["accuracy_m"]), float(end["accuracy_m"]))
                nearest = min(nearest, distance)
                minimum = min(minimum, distance - margin)
                maximum = min(maximum, distance + margin)

        if self.root is None:
            return nearest, minimum, maximum
        west, _, east, _ = self.root["bounds"]
        longitude = float(point["longitude"])
        if east - west >= 180 or max(abs(west - longitude), abs(east - longitude)) >= 180:
            # Antimeridiano: preserva o calculo original, sem usar limites inadequados.
            evaluate(self.segments)
            return nearest, minimum, maximum

        sequence = count()
        heap = [(self._lower_bound(point, self.root), next(sequence), self.root)]
        while heap:
            lower, _, node = heappop(heap)
            if (lower >= nearest
                    and lower - accuracy - node["max_accuracy"] >= minimum
                    and lower + accuracy >= maximum):
                continue
            if "segments" in node:
                evaluate(node["segments"])
            else:
                for child in node["children"]:
                    heappush(heap, (self._lower_bound(point, child), next(sequence), child))
        return nearest, minimum, maximum
