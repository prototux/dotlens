"""In-memory TTL cache, plus an optional disk copy of the last good answers (served when every source fails)."""
import json
import os
import re
import tempfile
import threading
import time
from typing import Any, Callable, Optional


class TtlCache:
    """Values expire [ttl] seconds after they were put. [clock] is monotonic seconds (tests pass a fake)."""

    def __init__(self, clock: Callable[[], float] = time.monotonic):
        self._clock = clock
        self._items: dict[str, tuple[float, Any]] = {}
        self._lock = threading.Lock()

    def get(self, key: str) -> Optional[Any]:
        with self._lock:
            item = self._items.get(key)
            if item is None:
                return None
            expires, value = item
            if self._clock() >= expires:
                del self._items[key]
                return None
            return value

    def put(self, key: str, value: Any, ttl: float) -> None:
        with self._lock:
            self._items[key] = (self._clock() + ttl, value)

    def __len__(self) -> int:
        with self._lock:
            return len(self._items)


class DiskCache:
    """One JSON file per key under [directory]: the last answer that came from a source, with its wall time."""

    def __init__(self, directory: str, clock: Callable[[], float] = time.time):
        self._dir = directory
        self._clock = clock
        os.makedirs(directory, exist_ok=True)

    def put(self, key: str, value: Any) -> None:
        """Written to a temp file of its own, then renamed over the old copy: readers see the old or the new file,
        never a half-written one, and concurrent writers (threads or gunicorn workers) never share a temp file."""
        path = self._path(key)
        fd, tmp = tempfile.mkstemp(dir=self._dir, prefix=os.path.basename(path) + ".", suffix=".tmp")
        try:
            with os.fdopen(fd, "w", encoding="utf-8") as f:
                json.dump({"saved": self._clock(), "value": value}, f)
            os.replace(tmp, path)
        except BaseException:
            try:
                os.unlink(tmp)
            except OSError:
                pass
            raise

    def get(self, key: str, max_age: float) -> Optional[Any]:
        """The saved value when it is at most [max_age] seconds old; None when absent, too old or unreadable."""
        try:
            with open(self._path(key), encoding="utf-8") as f:
                saved = json.load(f)
        except (OSError, ValueError):
            return None
        if self._clock() - saved.get("saved", 0) > max_age:
            return None
        return saved.get("value")

    def _path(self, key: str) -> str:
        # Keys hold symbols (^GSPC, BRK.B): keep file names to a safe alphabet.
        return os.path.join(self._dir, re.sub(r"[^A-Za-z0-9_.-]", "_", key) + ".json")
