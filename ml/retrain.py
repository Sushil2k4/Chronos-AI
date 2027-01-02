"""One manually triggered offline worker per application. No serving mutations."""
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from threading import Lock
import subprocess
import sys


class Retrainer:
    def __init__(self):
        self.pool = ThreadPoolExecutor(max_workers=1)
        self.lock = Lock()
        self.current = None

    def submit(self):
        with self.lock:
            if self.current is not None and not self.current.done():
                return self.current
            self.current = self.pool.submit(
                subprocess.run,
                [sys.executable, str(Path(__file__).with_name("lifecycle.py")), "train"],
                timeout=120, check=True)
            return self.current

    def close(self):
        self.pool.shutdown(wait=True, cancel_futures=True)


if __name__ == "__main__":
    worker = Retrainer()
    try:
        worker.submit().result()
    finally:
        worker.close()
