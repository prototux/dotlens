# stocks-proxy

A small caching proxy for the glasses' stocks widget (decision D33). The app asks it, never Yahoo: quotes come
from **Stooq** first and **yfinance** (Yahoo) when Stooq has no answer, and are cached so a dashboard polling every
few minutes costs almost no upstream calls. When every source fails, the last good answer is served from the disk
cache (marked `"stale": true`) for up to a day.

Part of NothingEven, GPL-3.0-or-later.

## API

All answers are JSON. Symbols are Yahoo-style (`AAPL`, `MSFT`, `^GSPC`, `SAP.DE`); a plain US ticker becomes
`<ticker>.us` on Stooq.

| Request | Answer |
|---|---|
| `GET /quote/AAPL,MSFT` (at most 20) | `{"quotes": [{"symbol", "price", "change_percent", "previous_close", "time", "source"}], "errors": {"SYMBOL": "why"}}` |
| `GET /intraday/AAPL?range=1d&interval=5m` | `{"symbol", "range", "interval", "t": [epoch s], "c": [close], "previous_close", "source"}`; 502 with `{"error"}` when no source has bars |
| `GET /health` | `{"status": "ok", "sources": ["stooq", "yfinance"]}` |

`range` is `1d` or `5d`, `interval` one of `5m`, `15m`, `30m`, `60m`, `1h`. Bad input is a 400 with `{"error"}`.

In the app: Dashboard -> Stocks -> provider "Stocks proxy", or in `config.toml`:

```toml
[stocks]
provider = "proxy"
proxy_url = "http://stocks.lan:8765"
symbols = ["AAPL", "^GSPC"]
```

## Run it

With a virtual environment:

```bash
python3 -m venv .venv
.venv/bin/pip install -r requirements.txt
.venv/bin/python -m stocks_proxy --host 127.0.0.1 --port 8765        # Flask's server, to try it
.venv/bin/gunicorn --bind 127.0.0.1:8765 --workers 1 --threads 4 "stocks_proxy.app:create_app()"
```

With Docker:

```bash
docker build -t stocks-proxy .
docker run -d --name stocks-proxy -p 127.0.0.1:8765:8765 -v stocks-cache:/var/cache/stocks-proxy stocks-proxy
```

As a service: `stocks-proxy.service` is an example systemd unit (gunicorn from a venv in `/opt/stocks-proxy`).

Keep one worker: the in-memory cache lives in the process.

Settings (environment):

| Variable | Default | |
|---|---|---|
| `STOCKS_PROXY_QUOTE_TTL` | `60` | seconds a quote is reused |
| `STOCKS_PROXY_INTRADAY_TTL` | `300` | seconds an intraday series is reused |
| `STOCKS_PROXY_CACHE_DIR` | unset | directory of the disk copy; unset: memory only |

The proxy has no authentication: bind it to localhost or a trusted network (VPN, LAN). To reach it from a
phone over plain `http://`, list its host in the app's `[network] cleartext_hosts`.

## Tests

```bash
python3 -m venv .venv && .venv/bin/pip install -r requirements-dev.txt
.venv/bin/python -m pytest
```

The tests use fake upstreams; nothing calls Stooq or Yahoo.

## Unverified

Written from documentation, not checked against live answers:

- Stooq's `/q/l/?f=sd2t2ohlcv&h&e=csv` quote columns, the previous close taken from the daily download
  (`/q/d/l/?i=d`), the intraday download (`/q/d/l/?i=5`), the time zone of its times (read as UTC) and the index
  symbol table (`^GSPC` -> `^spx`, ...). Reports from 2026 say Stooq's CSV downloads may need a free key and have a
  daily limit; when Stooq refuses, the proxy falls back to yfinance.
- yfinance's `fast_info["last_price"]`/`["previous_close"]` and `history(period, interval)`: yfinance follows
  Yahoo's private endpoints and breaks when Yahoo changes them. Yahoo's terms allow personal, non-commercial use
  only.
