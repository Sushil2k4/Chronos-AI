import unittest

import numpy as np

from challengers import H, examples, simulate, workload
from train import dataset


class CandidateTest(unittest.TestCase):
    def test_features_available_before_future(self):
        prefix = workload(11, 30, False)
        a = prefix + [range(32)] * H
        b = prefix + [range(401, 420)] * H
        x, count = examples(a)
        alt, other = examples(b)
        np.testing.assert_equal(x, alt)
        original, labels = dataset(a, H)
        np.testing.assert_allclose(x[:, :4], original)
        np.testing.assert_equal(count > 0, labels)
        self.assertTrue(np.any(count != other))

    def test_two_identical_eligible_windows(self):
        trace = [range(3)] * (H+2)
        self.assertEqual(simulate(trace, [0.5]*6, 3), dict(calls=1, retrieved=3))
