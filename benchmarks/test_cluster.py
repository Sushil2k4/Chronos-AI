import unittest
from unittest.mock import patch
import cluster


class RoutingTest(unittest.TestCase):
    @patch("cluster.request", return_value=(None,0))
    def test_versioned_reconfiguration_and_fallback(self, request):
        r=cluster.Router("hybrid")
        r.configure([1,2,3],32)
        old=r.epoch
        self.assertLessEqual(len(r.plan(0,744,"east")),8)
        r.configure([2,3],48)
        with self.assertRaises(ValueError):
            r.query(0,2,"",old)
        with patch("cluster.fetch",side_effect=TimeoutError):
            with self.assertRaises(TimeoutError):
                r.query(0,2,"")
        self.assertEqual(1,len(r.members))
        self.assertEqual(1,r.stats["fallback"])

    @patch("cluster.request", return_value=(None,0))
    def test_uncertain_mutation_fences_readers(self, request):
        r=cluster.Router("time")
        r.configure([1],48)
        request.side_effect=TimeoutError
        with self.assertRaises(TimeoutError):
            r.adjust(8)
        self.assertFalse(r.members)
        with self.assertRaises(RuntimeError):
            r.query(1,4,"west")

    def test_minimal_rendezvous_movement(self):
        for key in range(1000):
            a=cluster.owner((1,2),key)
            b=cluster.owner((1,2,3),key)
            self.assertIn(b,(a,3))
