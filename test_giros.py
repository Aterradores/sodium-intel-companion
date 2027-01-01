import unittest
from giros import schedule, verify


class MotionChecks(unittest.TestCase):
    def setUp(self):
        tick = 50_000_000
        self.timing = [dict(frame_ns=tick, before_poll_ns=2_000_000, poll_to_submit_ns=6_000_000,
                            poll_to_present_ns=24_000_000) for _ in range(100)]
        self.events = []
        for i, instant in enumerate(schedule(5)):
            frame = (instant - 2_000_000 + tick - 1) // tick
            poll = frame * tick + 2_000_000
            yaw = 0.0 if i % 2 else 1.8
            self.events.append(dict(frame=frame + 1, due_ns=instant, poll_ns=poll, handler_ns=poll + 3000,
                                    turned_ns=poll + 300000, draw_ns=poll + 4000000,
                                    submit_ns=poll + 6000000, present_ns=poll + 24000000,
                                    delta_x=-12 if i % 2 else 12, prior_yaw=1.8 - yaw,
                                    player_yaw=yaw, camera_yaw=yaw))

    def test_recurrence_and_different_markers(self):
        self.assertEqual(220, len(list(schedule(40))))
        self.assertEqual([199475758, 342035811, 539727411], list(schedule(5))[:3])
        summary = verify(5, self.timing, self.events)
        self.assertEqual(len(self.events), summary['events'])
        self.assertEqual(23.997, summary['handler_present_median_ms'])
        self.assertEqual(3.997, summary['handler_draw_mean_ms'])
        self.assertEqual(.297, summary['handler_turned_p95_ms'])
        self.assertGreater(summary['due_present_mean_ms'], 24)
        self.assertLessEqual(summary['due_present_max_ms'], 74)

    def test_empty_truncated_or_incomplete_sequence(self):
        for frames, events in [(self.timing, []), ([], self.events), (self.timing, self.events[:-1]),
                               (self.timing[:-1], self.events), (self.timing, self.events * 2)]:
            with self.assertRaises(ValueError):
                verify(5, frames, events)

    def test_nearest_poll_required_even_if_other_times_are_consistent(self):
        event = self.events[0]
        event['frame'] += 1
        for key in ('poll_ns', 'handler_ns', 'turned_ns', 'draw_ns', 'submit_ns', 'present_ns'):
            event[key] += 50_000_000
        with self.assertRaisesRegex(ValueError, 'primer cuadro'):
            verify(5, self.timing, self.events)

    def test_submission_and_next_frame_upper_bound(self):
        queue = [dict(frame=i+1, poll_to_queue_ns=7_000_000,
                      poll_to_completion_bound_ns=63_000_000 if i < 99 else -1) for i in range(100)]
        metrics = verify(5, self.timing, self.events, queue)
        self.assertEqual(6.997, metrics['handler_queue_median_ms'])
        self.assertEqual(62.997, metrics['handler_completion_bound_median_ms'])
        for key, value in [('frame', 3), ('poll_to_queue_ns', 5_000_000),
                           ('poll_to_completion_bound_ns', 56_000_000),
                           ('poll_to_completion_bound_ns', 75_000_000)]:
            changed = [dict(queue[0], **{key: value}), *queue[1:]]
            with self.subTest(key=key), self.assertRaises(ValueError):
                verify(5, self.timing, self.events, changed)
        with self.assertRaises(ValueError):
            verify(5, self.timing, self.events, queue[:-1])

    def test_wrong_direction_camera_or_stimulus(self):
        for key, value in [('delta_x', -12), ('prior_yaw', 1), ('player_yaw', -2),
                           ('camera_yaw', 0), ('camera_yaw', 'nan'), ('due_ns', 1)]:
            events = [dict(self.events[0], **{key: value}), *self.events[1:]]
            with self.subTest(key=key), self.assertRaises(ValueError):
                verify(5, self.timing, events)

    def test_cross_check_marker_order_and_frame_clock(self):
        ev = self.events[0]
        for key, value in [('handler_ns', ev['poll_ns'] - 1), ('turned_ns', ev['draw_ns'] + 1),
                           ('submit_ns', ev['submit_ns'] - 1), ('present_ns', ev['present_ns'] + 1)]:
            events = [dict(ev, **{key: value}), *self.events[1:]]
            with self.subTest(key=key), self.assertRaises(ValueError):
                verify(5, self.timing, events)
        self.timing[1]['before_poll_ns'] = -1
        with self.assertRaises(ValueError):
            verify(5, self.timing, self.events)


if __name__ == '__main__':
    unittest.main()
