from datetime import datetime
from itertools import accumulate, pairwise, takewhile
import json
import re
import unittest
from xml.etree import ElementTree

from driving_routes import ROOT, ROUTE_ASSETS, distance_m, load_route, scheduled_fixes


GPX = {"g": "http://www.topografix.com/GPX/1/1"}
START = (-122.499320, 37.757907)
END = (-122.506297, 37.750119)
DETOUR_JUNCTION = (-122.503542, 37.756793)


class DrivingRouteTest(unittest.TestCase):
    def test_app_fixtures_have_the_planned_endpoints_and_lengths(self):
        for mode, expected_length in (("direct", 1490.6), ("reroute", 1490.8)):
            with self.subTest(mode=mode):
                route = load_route(mode)
                self.assertEqual(route.position_at(0), START)
                self.assertEqual(route.position_at(route.length_m), END)
                self.assertAlmostEqual(route.length_m, expected_length, delta=1.0)
                self.assertEqual(len(route.positions), len(set(route.positions)))

    def test_detour_shares_lawton_until_44th_avenue_then_diverges(self):
        direct = load_route("direct")
        reroute = load_route("reroute")
        prefix = list(takewhile(lambda pair: pair[0] == pair[1], zip(direct.positions, reroute.positions)))
        self.assertEqual(prefix[-1][0], DETOUR_JUNCTION)
        actual_offset = sum(distance_m(first[0], second[0]) for first, second in pairwise(prefix))
        asset = json.loads((ROUTE_ASSETS / "sf-sunset-reroute.json").read_text(encoding="utf-8"))
        self.assertAlmostEqual(actual_offset, asset["rerouteAlongMeters"], delta=0.1)
        self.assertEqual(direct.position_at(480), reroute.position_at(480))
        self.assertGreater(distance_m(direct.position_at(560), reroute.position_at(560)), 100)

    def test_gpx_tracks_match_app_fixtures_and_retain_playback_timing(self):
        for mode in ("direct", "reroute"):
            with self.subTest(mode=mode):
                route = load_route(mode)
                gpx = ElementTree.parse(ROOT / "docs" / "test-routes" / f"sf-sunset-{mode}.gpx")
                track = gpx.findall("g:trk/g:trkseg/g:trkpt", GPX)
                positions = tuple((float(point.attrib["lon"]), float(point.attrib["lat"])) for point in track)
                self.assertEqual(positions, (START,) + route.positions + (END,))
                self.assertEqual(gpx.find("g:metadata/g:copyright", GPX).attrib["author"], "OpenStreetMap contributors")

                timestamps = []
                for point in track:
                    value = point.findtext("g:time", namespaces=GPX)
                    self.assertRegex(value, re.compile(r"^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\dZ$"))
                    timestamps.append(datetime.fromisoformat(value.replace("Z", "+00:00")))
                intervals = [(end - start).total_seconds() for start, end in pairwise(timestamps)]
                self.assertTrue(all(seconds > 0 for seconds in intervals))
                self.assertEqual(intervals[0], 15)
                self.assertEqual(intervals[-1], 10)

                drive_seconds = accumulate(intervals[1:-1])
                drive_metres = accumulate(distance_m(first, second) for first, second in pairwise(route.positions))
                for elapsed_s, travelled_m in zip(drive_seconds, drive_metres, strict=True):
                    self.assertAlmostEqual(elapsed_s, travelled_m / 10, delta=1.0)

    def test_replay_fixes_follow_the_segment_and_hold_the_exact_endpoint(self):
        self.assertEqual(
            scheduled_fixes(start=65, end=90, speed=10, hold=1.5),
            (
                (0.0, 65, 10),
                (1.0, 75, 10),
                (2.0, 85, 10),
                (2.5, 90, 0.0),
                (3.5, 90, 0.0),
                (4.0, 90, 0.0),
            ),
        )
        self.assertEqual(scheduled_fixes(0, 0, 10, 2), ((0, 0, 0), (1, 0, 0), (2, 0, 0)))

    def test_replay_rejects_invalid_offsets_and_timing(self):
        with self.assertRaises(ValueError):
            load_route("unknown")
        with self.assertRaises(ValueError):
            load_route("direct").position_at(-1)
        with self.assertRaises(ValueError):
            scheduled_fixes(90, 65, 10, 0)
        with self.assertRaises(ValueError):
            scheduled_fixes(0, 100, 0, 0)


if __name__ == "__main__":
    unittest.main()
