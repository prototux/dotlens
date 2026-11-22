"""The upstream parsers against recorded-shape answers (written from the docs, not captured: unverified)."""
from datetime import datetime, timezone

import pytest

from stocks_proxy.sources import SourceError, StooqSource, YFinanceSource, stooq_symbol

QUOTE_CSV = "Symbol,Date,Time,Open,High,Low,Close,Volume\nAAPL.US,2026-11-20,22:00:09,188.1,190.2,187.9,189.5,51234567\n"
DAILY_CSV = (
    "Date,Open,High,Low,Close,Volume\n"
    "2026-11-18,186,188,185,187.0,1\n"
    "2026-11-19,187,189,186,188.0,1\n"
    "2026-11-20,188,190,187,189.5,1\n"
)
INTRADAY_CSV = (
    "Date,Time,Open,High,Low,Close,Volume\n"
    "2026-11-19,21:55:00,1,1,1,187.9,1\n"
    "2026-11-20,15:30:00,1,1,1,188.2,1\n"
    "2026-11-20,15:35:00,1,1,1,N/D,1\n"
    "2026-11-20,15:40:00,1,1,1,188.6,1\n"
)


class FakeWeb:
    def __init__(self, routes):
        self.routes = routes
        self.urls = []

    def __call__(self, url):
        self.urls.append(url)
        for key, body in self.routes.items():
            if key in url:
                if isinstance(body, Exception):
                    raise body
                return body
        raise SourceError("unreachable: 404")


def test_symbols_map_to_stooq_listings():
    assert stooq_symbol("AAPL") == "aapl.us"
    assert stooq_symbol("SAP.DE") == "sap.de"
    assert stooq_symbol("^GSPC") == "^spx"


def test_stooq_quote_takes_the_previous_close_from_the_day_before():
    web = FakeWeb({"/q/l/": QUOTE_CSV, "/q/d/l/": DAILY_CSV})
    q = StooqSource(web).quote("AAPL")
    assert (q.price, q.previous_close, q.source) == (189.5, 188.0, "stooq")
    assert q.change_percent == pytest.approx((189.5 - 188.0) / 188.0 * 100)
    assert q.time == "2026-11-20T22:00:09"
    assert "s=aapl.us" in web.urls[0]


def test_stooq_unknown_symbol_and_missing_daily_file():
    web = FakeWeb({"/q/l/": "Symbol,Date,Time,Open,High,Low,Close,Volume\nNOPE.US,N/D,N/D,N/D,N/D,N/D,N/D,N/D\n"})
    with pytest.raises(SourceError):
        StooqSource(web).quote("NOPE")
    only_quote = StooqSource(FakeWeb({"/q/l/": QUOTE_CSV}))
    assert only_quote.quote("AAPL").previous_close is None


def test_stooq_intraday_keeps_the_last_days_and_skips_gaps():
    s = StooqSource(FakeWeb({"/q/d/l/": INTRADAY_CSV})).intraday("AAPL", days=1, interval="5m")
    assert s.closes == [188.2, 188.6]
    assert s.times[0] == int(datetime(2026, 11, 20, 15, 30, tzinfo=timezone.utc).timestamp())
    with pytest.raises(SourceError):
        StooqSource(FakeWeb({"/q/d/l/": DAILY_CSV})).intraday("AAPL", days=1, interval="5m")


class FakeSeries:
    def __init__(self, items):
        self._items = items

    def items(self):
        return iter(self._items)

    def __len__(self):
        return len(self._items)


class FakeTicker:
    def __init__(self, symbol, info, bars):
        self.symbol = symbol
        self.fast_info = info
        self._bars = bars

    def history(self, period, interval):
        self.asked = (period, interval)
        return {"Close": FakeSeries(self._bars)}


class FakeYf:
    def __init__(self, info=None, bars=(), fail=False):
        self.info, self.bars, self.fail = info or {}, list(bars), fail

    def Ticker(self, symbol):  # noqa: N802 - yfinance's name
        if self.fail:
            raise RuntimeError("Too Many Requests")
        return FakeTicker(symbol, self.info, self.bars)


def test_yfinance_quote_and_intraday():
    stamp = datetime(2026, 11, 20, 15, 30, tzinfo=timezone.utc)
    yf = FakeYf({"last_price": 420.5, "previous_close": 415.0}, [(stamp, 419.0), (stamp, float("nan"))])
    q = YFinanceSource(yf).quote("MSFT")
    assert (q.price, q.previous_close, q.source) == (420.5, 415.0, "yfinance")
    s = YFinanceSource(yf).intraday("MSFT", 1, "5m")
    assert (s.times, s.closes, s.previous_close) == ([int(stamp.timestamp())], [419.0], 415.0)


def test_yfinance_failures_become_source_errors():
    with pytest.raises(SourceError, match="RuntimeError"):
        YFinanceSource(FakeYf(fail=True)).quote("MSFT")
    with pytest.raises(SourceError):
        YFinanceSource(FakeYf({})).quote("MSFT")
