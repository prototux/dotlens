"""The HTTP API (Flask). Read-only, no auth: bind it to localhost or a trusted network (see README)."""
import os
import re
from typing import Optional

from flask import Flask, jsonify, request

from .cache import DiskCache, TtlCache
from .service import StocksService
from .sources import StooqSource, YFinanceSource

# Yahoo/Stooq symbols: letters, digits and ^ . - = (indices, share classes, FX pairs).
SYMBOL = re.compile(r"^[A-Za-z0-9^.=\-]{1,20}$")
MAX_SYMBOLS = 20
RANGES = {"1d": 1, "5d": 5}
INTERVALS = {"5m", "15m", "30m", "60m", "1h"}


def service_from_env() -> StocksService:
    """`STOCKS_PROXY_QUOTE_TTL`, `STOCKS_PROXY_INTRADAY_TTL` (seconds), `STOCKS_PROXY_CACHE_DIR` (disk copy, optional)."""
    cache_dir = os.environ.get("STOCKS_PROXY_CACHE_DIR")
    return StocksService(
        [StooqSource(), YFinanceSource()],
        TtlCache(),
        DiskCache(cache_dir) if cache_dir else None,
        quote_ttl_s=float(os.environ.get("STOCKS_PROXY_QUOTE_TTL", "60")),
        intraday_ttl_s=float(os.environ.get("STOCKS_PROXY_INTRADAY_TTL", "300")),
    )


def create_app(service: Optional[StocksService] = None) -> Flask:
    app = Flask(__name__)
    app.json.sort_keys = False
    svc = service or service_from_env()

    @app.get("/health")
    def health():
        return jsonify(status="ok", sources=svc.source_names)

    @app.get("/quote/<symbols>")
    def quote(symbols: str):
        wanted = [s.strip() for s in symbols.split(",") if s.strip()]
        bad = [s for s in wanted if not SYMBOL.match(s)]
        if not wanted or bad:
            return _error(400, f"bad symbol(s): {bad or symbols}")
        if len(wanted) > MAX_SYMBOLS:
            return _error(400, f"at most {MAX_SYMBOLS} symbols")
        quotes, errors = svc.quotes([s.upper() for s in dict.fromkeys(wanted)])
        return jsonify(quotes=quotes, errors=errors)

    @app.get("/intraday/<symbol>")
    def intraday(symbol: str):
        if not SYMBOL.match(symbol):
            return _error(400, "bad symbol")
        days = RANGES.get(request.args.get("range", "1d"))
        interval = request.args.get("interval", "5m")
        if days is None or interval not in INTERVALS:
            return _error(400, f"range is one of {sorted(RANGES)}, interval one of {sorted(INTERVALS)}")
        result = svc.intraday(symbol.upper(), days, interval)
        if isinstance(result, str):
            return _error(502, result)
        return jsonify(result)

    return app


def _error(status: int, message: str):
    return jsonify(error=message), status
