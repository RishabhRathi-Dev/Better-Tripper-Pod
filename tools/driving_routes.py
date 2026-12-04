"""Road geometry and timing for the public emulator driving fixtures."""

from bisect import bisect_right
from dataclasses import dataclass
import json
import math
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
ROUTE_ASSETS = ROOT / "app" / "src" / "debug" / "assets" / "gps-replay"
EARTH_RADIUS_M = 6_371_008.8
MAX_ROUTE_LENGTH_M = 5_000
MAX_FIXES = 10_000


def distance_m(first, second):
    first_lon, first_lat = map(math.radians, first)
    second_lon, second_lat = map(math.radians, second)
    half_lat_delta = (second_lat - first_lat) / 2
    half_lon_delta = (second_lon - first_lon) / 2
    chord = (
        math.sin(half_lat_delta) ** 2
        + math.cos(first_lat) * math.cos(second_lat) * math.sin(half_lon_delta) ** 2
    )
    return 2 * EARTH_RADIUS_M * math.asin(math.sqrt(min(1.0, chord)))


@dataclass(frozen=True)
class Route:
    positions: tuple[tuple[float, float], ...]
    _offsets_m: tuple[float, ...]

    @property
    def length_m(self):
        return self._offsets_m[-1]

    def position_at(self, offset_m):
        if not 0 <= offset_m <= self.length_m:
            raise ValueError(f"Route offset must be between 0 and {self.length_m:.3f} m.")
        if offset_m == self.length_m:
            return self.positions[-1]

        index = bisect_right(self._offsets_m, offset_m) - 1
        start_m = self._offsets_m[index]
        end_m = self._offsets_m[index + 1]
        fraction = (offset_m - start_m) / (end_m - start_m)
        lon, lat = self.positions[index]
        next_lon, next_lat = self.positions[index + 1]
        return lon + (next_lon - lon) * fraction, lat + (next_lat - lat) * fraction


def load_route(mode):
    if mode not in ("direct", "reroute"):
        raise ValueError("Choose the direct or reroute fixture.")

    source = json.loads((ROUTE_ASSETS / f"sf-sunset-{mode}.json").read_text(encoding="utf-8"))
    positions = []
    offsets_m = []
    for raw_position in source["coordinates"]:
        lon, lat = map(float, raw_position)
        if not (-180 <= lon <= 180 and -90 <= lat <= 90):
            raise ValueError("Fixture coordinates must be within WGS84 bounds.")
        position = lon, lat
        if positions and position == positions[-1]:
            continue
        offset_m = offsets_m[-1] + distance_m(positions[-1], position) if positions else 0.0
        positions.append(position)
        offsets_m.append(offset_m)

    if len(positions) < 2 or not 0.1 <= offsets_m[-1] <= MAX_ROUTE_LENGTH_M:
        raise ValueError(f"Expected a road fixture between 0.1 and {MAX_ROUTE_LENGTH_M} m.")
    return Route(tuple(positions), tuple(offsets_m))


def scheduled_fixes(start, end, speed, hold):
    """Return (elapsed seconds, route offset in metres, speed in m/s) fixes."""
    if not (0 <= start <= end < math.inf and 0 < speed < math.inf and 0 <= hold < math.inf):
        raise ValueError("Use finite, ordered offsets, positive speed, and a nonnegative hold.")

    duration = (end - start) / speed
    if duration + hold > MAX_FIXES - 3:
        raise ValueError(f"Replay must fit within {MAX_FIXES} scheduled fixes.")

    # Preserve the exact final position and dwell even when either time is fractional.
    fixes = [(0.0, start, speed if start < end else 0.0)]
    fixes.extend((float(second), start + second * speed, speed) for second in range(1, math.ceil(duration)))
    if start < end:
        fixes.append((duration, end, 0.0))
    fixes.extend((duration + min(second, hold), end, 0.0) for second in range(1, math.ceil(hold) + 1))
    return tuple(fixes)
