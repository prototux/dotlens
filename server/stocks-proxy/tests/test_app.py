"""The HTTP API with fake sources: fallback order, caching, the disk copy, input checks."""
import pytest

from stocks_proxy.app import create_app
from stocks_proxy.cache import DiskCache, TtlCache
from stocks_proxy.service import StocksService
from stocks_proxy.sources import Quote, Series, SourceError


class Clock:
    def __init__(self):
        self.now = 1000.0

    def __call__(self):
        return self.now


class FakeSource:
    def __init__(self, name, prices=None, series=None):
        self.name = name
        self.prices = prices or {}
        self.series = series or {}
        self.calls = []

    def quote(self, symbol):
        self.calls.append(symbol)
        if symbol not in self.prices:
            raise SourceError("no price")
        return Quote(symbol, self.prices[symbol], 100.0, None, self.name)

    def intraday(self, symbol, days, interval):
        self.calls.append((symbol, days, interval))
        if symbol not in self.series:
            raise SourceError("no bars")
        return Series(symbol, [1, 2, 3], self.series[symbol], 99.5, self.name)


@pytest.fixture
def rig(tmp_path):
    clock = Clock()
    stooq = FakeSource("stooq", {"AAPL": 101.0}, {"AAPL": [100.123456, 100.5, 101.0]})
    yahoo = FakeSource("yfinance", {"AAPL": 999.0, "MSFT": 420.0})
    service = StocksService([stooq, yahoo], TtlCache(clock), DiskCache(str(tmp_path), clock), quote_ttl_s=60)
    client = create_app(service).test_client()
    return client, stooq, yahoo, clock


def test_quotes_come_from_the_first_source_that_answers(rig):
    client, stooq, yahoo, _ = rig
    body = client.get("/quote/aapl,MSFT,NOPE").get_json()
    assert [(q["symbol"], q["price"], q["source"]) for q in body["quotes"]] == [("AAPL", 101.0, "stooq"), ("MSFT", 420.0, "yfinance")]
    assert body["quotes"][0]["change_percent"] == 1.0
    assert body["errors"] == {"NOPE": "stooq: no price; yfinance: no price"}
    assert "AAPL" not in yahoo.calls


def test_answers_are_cached_until_their_ttl(rig):
    client, stooq, _, clock = rig
    client.get("/quote/AAPL")
    client.get("/quote/AAPL")
    assert stooq.calls.count("AAPL") == 1
    clock.now += 61
    client.get("/quote/AAPL")
    assert stooq.calls.count("AAPL") == 2


def test_the_disk_copy_stands_in_when_every_source_fails(rig):
    client, stooq, yahoo, clock = rig
    client.get("/quote/AAPL")
    stooq.prices.clear()
    yahoo.prices.clear()
    clock.now += 61
    q = client.get("/quote/AAPL").get_json()["quotes"][0]
    assert (q["price"], q["stale"]) == (101.0, True)
    # Too old: nothing to serve.
    clock.now += 2 * 86_400
    assert client.get("/quote/AAPL").get_json()["errors"]["AAPL"].startswith("stooq")


def test_intraday_is_compact_for_the_sparkline(rig):
    client, _, yahoo, _ = rig
    body = client.get("/intraday/AAPL?range=1d&interval=5m").get_json()
    assert body == {
        "symbol": "AAPL", "range": "1d", "interval": "5m", "t": [1, 2, 3], "c": [100.1235, 100.5, 101.0],
        "previous_close": 99.5, "source": "stooq",
    }
    failed = client.get("/intraday/MSFT")
    assert failed.status_code == 502
    assert ("MSFT", 1, "5m") in yahoo.calls


def test_bad_input_is_refused(rig):
    client, *_ = rig
    assert client.get("/quote/AA$PL").status_code == 400
    assert client.get("/quote/" + ",".join(f"S{i}" for i in range(21))).status_code == 400
    assert client.get("/intraday/AAPL?range=1y").status_code == 400
    assert client.get("/intraday/AAPL?interval=1s").status_code == 400


def test_health(rig):
    client, *_ = rig
    assert client.get("/health").get_json() == {"status": "ok", "sources": ["stooq", "yfinance"]}
