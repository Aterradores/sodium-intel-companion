from tramos import FIELDS, sections
from unittest import TestCase


def frame(ms):
    return dict(frame_ns=ms*1000000, before_poll_ns=0, poll_to_present_ns=ms*1000000,
                wait_ns=10000, acquire_ns=33, present_ns=457)


def gc(start, end):
    return dict(begin_ns=start*1000000, end_ns=end*1000000)


def read(part):
    return dict(zip(FIELDS, part, strict=True))


class FrameIntervals(TestCase):
    def test_start_boundary_and_ties(self):
        s=sections([frame(200)]*5+[frame(5),frame(995)],[],[],2)
        self.assertEqual(5,read(s[0])['count'])
        self.assertEqual(1,read(s[0])['frame_no'])
        self.assertEqual(7,read(s[1])['frame_no'])
        self.assertEqual(1005,read(s[1])['begin_ms'])
        self.assertEqual(5,read(s[1])['p50_ms'])

    def test_overlapping_or_clipped_pause_reports(self):
        a=read(sections([frame(300),frame(600),frame(100)],[],
                        [gc(200,310),gc(295,307),gc(390,430),gc(400,500),gc(840,950)],1)[0])
        self.assertEqual(180,a['gc_overlap_ms'])
        self.assertEqual(2,a['frame_no'])

    def test_sensor_boundaries_and_uncovered_edges(self):
        sensors=[dict(monotonic_ns=i*10**9, render_runnable_ns=(i-1)*100000000) for i in (1,2)]
        s=sections([frame(1000)]*3,sensors,[],3)
        self.assertIsNone(read(s[0])['runnable_pct'])
        self.assertEqual(10,read(s[1])['runnable_pct'])
        self.assertIsNone(read(s[2])['sensor_begin_ms'])

    def test_stalled_second_and_missing_gc_data(self):
        s=sections([frame(2001),frame(999)],[],None,3)
        self.assertEqual(0,read(s[1])['count'])
        self.assertIsNone(read(s[1])['worst_ms'])
        self.assertIsNone(read(s[0])['gc_overlap_ms'])
        self.assertEqual(2,read(s[2])['frame_no'])

    def test_reject_wrong_times(self):
        for args in [([],[],[],1),([frame(1001),frame(1)],[],[],1),
                     ([frame(1000)],[dict(monotonic_ns=-1)],[],1),([frame(1000)],[],[gc(0,1010)],1)]:
            with self.assertRaises(ValueError):sections(*args)
