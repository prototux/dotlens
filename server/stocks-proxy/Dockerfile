FROM python:3.13-slim
WORKDIR /app
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY stocks_proxy ./stocks_proxy
RUN useradd --system --no-create-home proxy && mkdir -p /var/cache/stocks-proxy && chown proxy /var/cache/stocks-proxy
USER proxy
ENV STOCKS_PROXY_CACHE_DIR=/var/cache/stocks-proxy
EXPOSE 8765
# One worker: the cache lives in the process. Threads serve concurrent dashboards.
CMD ["gunicorn", "--bind", "0.0.0.0:8765", "--workers", "1", "--threads", "4", "stocks_proxy.app:create_app()"]
