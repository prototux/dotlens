"""The disk copy: concurrent writers never share a temp file, a failed write keeps the old copy."""
import os
import threading

import pytest

from stocks_proxy.cache import DiskCache


def test_concurrent_writers_of_one_key_leave_one_whole_file(tmp_path):
    cache = DiskCache(str(tmp_path), clock=lambda: 1000.0)
    errors = []

    def write(n):
        try:
            for i in range(50):
                cache.put("quote:AAPL", {"writer": n, "i": i, "pad": "x" * 4096})
        except Exception as e:  # noqa: BLE001 - the test reports any failure
            errors.append(e)

    threads = [threading.Thread(target=write, args=(n,)) for n in range(8)]
    for t in threads:
        t.start()
    for t in threads:
        t.join()
    assert errors == []
    value = cache.get("quote:AAPL", max_age=60)
    assert value["i"] == 49 and len(value["pad"]) == 4096
    assert os.listdir(tmp_path) == ["quote_AAPL.json"]


def test_a_failed_write_keeps_the_old_copy_and_no_temp_file(tmp_path):
    cache = DiskCache(str(tmp_path), clock=lambda: 1000.0)
    cache.put("k", {"price": 1})
    with pytest.raises(TypeError):
        cache.put("k", {"price": object()})
    assert cache.get("k", max_age=60) == {"price": 1}
    assert os.listdir(tmp_path) == ["k.json"]
