"""Upstream sources. Each returns plain data or raises SourceError; nothing here caches or retries."""
import csv
import io
import urllib.error
import urllib.parse
import urllib.request
from dataclasses import dataclass
from datetime import datetime, timezone
from typing import Callable, Optional

USER_AGENT = "nothingeven-stocks-proxy/1"
TIMEOUT_S = 10

# Yahoo-style index symbols -> Stooq's. Unverified beyond the S&P 500 (Stooq's own symbol list is the reference).
STOOQ_INDICES = {"^GSPC": "^spx", "^DJI": "^dji", "^IXIC": "^ndq", "^NDX": "^ndx", "^FTSE": "^ukx", "^GDAXI": "^dax"}

# Proxy interval -> Stooq `i` parameter of /q/d/l/. Intraday downloads are unverified (Stooq documents only daily).
STOOQ_INTERVALS = {"5m": "5", "15m": "15", "30m": "30", "60m": "60", "1h": "60"}


class SourceError(Exception):
    """The source has no answer for this request (unknown symbol, blocked, malformed reply)."""


@dataclass
class Quote:
    symbol: str
    price: float
    previous_close: Optional[float]
    time: Optional[str]
    source: str

    @property
    def change_percent(self) -> Optional[float]:
        if not self.previous_close:
            return None
        return (self.price - self.previous_close) / self.previous_close * 100


@dataclass
class Series:
    symbol: str
    times: list[int]
    closes: list[float]
    previous_close: Optional[float]
    source: str


Fetch = Callable[[str], str]


def http_get(url: str) -> str:
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    try:
        with urllib.request.urlopen(request, timeout=TIMEOUT_S) as response:
            return response.read().decode("utf-8", "replace")
    except (urllib.error.URLError, TimeoutError, OSError) as e:
        raise SourceError(f"unreachable: {type(e).__name__}") from e


def stooq_symbol(symbol: str) -> str:
    """AAPL -> aapl.us (US listing by default), SAP.DE -> sap.de, ^GSPC -> ^spx."""
    if symbol in STOOQ_INDICES:
        return STOOQ_INDICES[symbol]
    s = symbol.lower()
    return s if "." in s or s.startswith("^") else s + ".us"


def _number(value: str) -> Optional[float]:
    try:
        n = float(value)
    except (TypeError, ValueError):
        return None  # Stooq writes N/D for unknown symbols
    return n if n == n and n not in (float("inf"), float("-inf")) else None


def _rows(text: str) -> list[dict[str, str]]:
    rows = list(csv.DictReader(io.StringIO(text.strip())))
    if not rows or "Close" not in rows[0]:
        raise SourceError("no CSV rows")
    return rows


class StooqSource:
    """Stooq's CSV downloads: `/q/l/` for the last price, `/q/d/l/` for daily (previous close) and intraday bars."""

    name = "stooq"

    def __init__(self, fetch: Fetch = http_get, base: str = "https://stooq.com"):
        self._fetch = fetch
        self._base = base

    def quote(self, symbol: str) -> Quote:
        s = stooq_symbol(symbol)
        rows = _rows(self._fetch(self._url("/q/l/", s=s, f="sd2t2ohlcv", h="", e="csv")))
        last = rows[0]
        price = _number(last.get("Close"))
        if price is None:
            raise SourceError("no price")
        when = f"{last.get('Date')}T{last.get('Time')}" if last.get("Date") and last.get("Time") else None
        return Quote(symbol, price, self._previous_close(s, last.get("Date")), when, self.name)

    def intraday(self, symbol: str, days: int, interval: str) -> Series:
        i = STOOQ_INTERVALS.get(interval)
        if i is None:
            raise SourceError(f"interval {interval} not offered")
        rows = _rows(self._fetch(self._url("/q/d/l/", s=stooq_symbol(symbol), i=i)))
        if "Time" not in rows[0]:
            raise SourceError("no intraday bars")
        dates = sorted({r["Date"] for r in rows})[-days:]
        times, closes = [], []
        for r in rows:
            close = _number(r.get("Close"))
            if r["Date"] not in dates or close is None:
                continue
            # Stooq's times are not documented as UTC; read as UTC (unverified).
            stamp = datetime.strptime(f"{r['Date']} {r['Time']}", "%Y-%m-%d %H:%M:%S").replace(tzinfo=timezone.utc)
            times.append(int(stamp.timestamp()))
            closes.append(close)
        if not closes:
            raise SourceError("no bars in range")
        return Series(symbol, times, closes, None, self.name)

    def _previous_close(self, s: str, today: Optional[str]) -> Optional[float]:
        try:
            rows = _rows(self._fetch(self._url("/q/d/l/", s=s, i="d")))
        except SourceError:
            return None
        before = [r for r in rows if r.get("Date") != today]
        return _number(before[-1].get("Close")) if before else None

    def _url(self, path: str, **query: str) -> str:
        return self._base + path + "?" + urllib.parse.urlencode(query, safe="^")


class YFinanceSource:
    """Yahoo through yfinance (Apache-2.0). Breaks when Yahoo changes; that is why it is the fallback (D33)."""

    name = "yfinance"

    def __init__(self, yf=None):
        self._yf = yf

    def quote(self, symbol: str) -> Quote:
        info = self._call(lambda: self._ticker(symbol).fast_info)
        price = _number(self._field(info, "last_price"))
        if price is None:
            raise SourceError("no price")
        return Quote(symbol, price, _number(self._field(info, "previous_close")), None, self.name)

    def intraday(self, symbol: str, days: int, interval: str) -> Series:
        ticker = self._ticker(symbol)
        frame = self._call(lambda: ticker.history(period=f"{days}d", interval=interval))
        closes = frame["Close"] if frame is not None and "Close" in frame else None
        if closes is None or len(closes) == 0:
            raise SourceError("no bars")
        times, values = [], []
        for stamp, close in closes.items():
            n = _number(close)
            if n is not None:
                times.append(int(stamp.timestamp()))
                values.append(n)
        try:
            previous = _number(self._field(self._call(lambda: ticker.fast_info), "previous_close"))
        except SourceError:
            previous = None  # the sparkline works without its baseline
        return Series(symbol, times, values, previous, self.name)

    def _ticker(self, symbol: str):
        if self._yf is None:
            import yfinance  # imported late: heavy (pandas), and tests inject a fake

            self._yf = yfinance
        return self._yf.Ticker(symbol)

    @staticmethod
    def _field(info, name: str):
        try:
            return info[name]
        except (KeyError, TypeError):
            return getattr(info, name, None)

    @staticmethod
    def _call(block):
        try:
            return block()
        except SourceError:
            raise
        except Exception as e:  # yfinance raises anything from KeyError to its own rate-limit errors
            raise SourceError(f"yfinance: {type(e).__name__}") from e
