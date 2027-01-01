import unittest
import numpy as np
from train import trace, dataset, SEEDS


class TrainingTest(unittest.TestCase):
    def test_censoring(self):
        x, y = dataset([[1], [2], [1], [3]], 2)
        self.assertEqual(y.tolist(), [1, 0])
        alt, _ = dataset([[1], [2], [2], [2]], 2)
        np.testing.assert_array_equal(x, alt)

    def test_seed_isolation(self):
        self.assertEqual(list(trace(71)), list(trace(71)))
        self.assertEqual(len(set(SEEDS)), 3)
        self.assertNotEqual(list(trace(71)), list(trace(991)))
