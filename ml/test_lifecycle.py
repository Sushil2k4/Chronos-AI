import json
import tempfile
import unittest
from pathlib import Path
from lifecycle import BASE, digest, transition

class RegistryTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.path = Path(self.tmp.name)/"catalog.json"
        self.base = BASE.read_bytes()
        self.model = json.loads(self.base)
        self.model["training"] = {"candidate":{"brier":.1},"champion":{"brier":.2}}
        self.results = [dict(capacity=c, champion=b, requests=600, work=100 if b else 95, ns=350)
                        for b in [True,False] for c in [24,96]]

    def update(self):
        raw = json.dumps(self.model).encode()
        return transition(self.path,self.base,raw,dict(digest=digest(raw),results=self.results))

    def test_round_trip_and_stale_validation(self):
        self.assertEqual("promoted",self.update())
        previous = self.path.read_bytes()
        with self.assertRaises(ValueError):
            self.update()
        self.assertEqual(previous,self.path.read_bytes())
        transition(self.path,self.base,rollback=True)
        self.assertEqual(digest(self.base),json.loads(self.path.read_bytes())["active"]["id"])

    def test_schema_and_corruption(self):
        self.model["features"].reverse()
        with self.assertRaises(ValueError):
            self.update()
        self.assertFalse(self.path.exists())
        self.model["features"].reverse()
        self.update()
        state=json.loads(self.path.read_bytes())
        state["previous"]["model"]["bias"] += 1
        self.path.write_text(json.dumps(state))
        with self.assertRaises(ValueError):
            transition(self.path,self.base,rollback=True)

    def test_no_offsetting_regression(self):
        self.results[-1]["work"] = 101
        self.assertEqual("rejected",self.update())
        self.results[-1]["work"] = 95
        self.results[-1]["ns"] = 501
        self.assertEqual("rejected",self.update())
        self.results[-1]["ns"] = 350
        self.model["training"]["candidate"]["brier"] = .21
        self.assertEqual("rejected",self.update())
        self.assertEqual(digest(self.base),json.loads(self.path.read_bytes())["active"]["id"])
