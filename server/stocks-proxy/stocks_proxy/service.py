"""Quotes and intraday series from the first source that answers, cached in memory and optionally on disk."""
from typing import Optional, Sequence

from .cache import DiskCache, TtlCache
from .sources import Quote, Series, SourceError


# Ours: how long a stale disk answer stands in before the sources are asked again.
STALE_RETRY_S = 60


class StocksService:
    """[sources] are tried in order (Stooq, then yfinance). A failure is not cached, so the next call retries;
    when every source fails, the disk copy of the last good answer (at most [stale_s] old) is served, marked stale."""

    def __init__(
        self,
        sources: Sequence,
        memory: TtlCache,
        disk: Optional[DiskCache] = None,
        quote_ttl_s: float = 60,
        intraday_ttl_s: float = 300,
        stale_s: float = 86_400,
    ):
        self._sources = list(sources)
        self._memory = memory
        self._disk = disk
        self._quote_ttl = quote_ttl_s
        self._intraday_ttl = intraday_ttl_s
        self._stale = stale_s

    @property
    def source_names(self) -> list[str]:
        return [s.name for s in self._sources]

    def quotes(self, symbols: Sequence[str]) -> tuple[list[dict], dict[str, str]]:
        """Compact quote dicts in [symbols] order, and why each missing symbol has none."""
        quotes, errors = [], {}
        for symbol in symbols:
            result = self._cached(f"quote:{symbol}", self._quote_ttl, lambda src, s=symbol: _quote_json(src.quote(s)))
            if isinstance(result, str):
                errors[symbol] = result
            else:
                quotes.append(result)
        return quotes, errors

    def intraday(self, symbol: str, days: int, interval: str) -> dict | str:
        """The series dict, or why there is none."""
        key = f"intraday:{symbol}:{days}:{interval}"
        return self._cached(key, self._intraday_ttl, lambda src: _series_json(src.intraday(symbol, days, interval), days, interval))

    def _cached(self, key: str, ttl: float, ask) -> dict | str:
        hit = self._memory.get(key)
        if hit is not None:
            return hit
        reasons = []
        for source in self._sources:
            try:
                value = ask(source)
            except SourceError as e:
                reasons.append(f"{source.name}: {e}")
                continue
            self._memory.put(key, value, ttl)
            if self._disk is not None:
                self._disk.put(key, value)
            return value
        stale = self._disk.get(key, self._stale) if self._disk is not None else None
        if stale is not None:
            # Kept in memory too, so a blocked upstream is not asked again on every request.
            marked = {**stale, "stale": True}
            self._memory.put(key, marked, min(ttl, STALE_RETRY_S))
            return marked
        return "; ".join(reasons) or "no source configured"


def _round(x: Optional[float]) -> Optional[float]:
    return None if x is None else round(x, 4)


def _quote_json(q: Quote) -> dict:
    return {
        "symbol": q.symbol.upper(),
        "price": _round(q.price),
        "change_percent": _round(q.change_percent),
        "previous_close": _round(q.previous_close),
        "time": q.time,
        "source": q.source,
    }


def _series_json(s: Series, days: int, interval: str) -> dict:
    return {
        "symbol": s.symbol.upper(),
        "range": f"{days}d",
        "interval": interval,
        "t": s.times,
        "c": [_round(c) for c in s.closes],
        "previous_close": _round(s.previous_close),
        "source": s.source,
    }
