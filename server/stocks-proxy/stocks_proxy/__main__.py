"""`python -m stocks_proxy [--host H] [--port P]`: Flask's own server, for trying it out (use gunicorn to run it for real)."""
import argparse

from .app import create_app


def main() -> None:
    parser = argparse.ArgumentParser(description="NothingEven stocks proxy")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8765)
    args = parser.parse_args()
    create_app().run(host=args.host, port=args.port)


if __name__ == "__main__":
    main()
