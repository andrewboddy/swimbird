# Snapshot — Price & FX Take-Home

This directory contains a frozen daily price/FX snapshot for the take-home exercise.
Use it as the single source of truth. Don't make live network calls.


## Contents

```
snapshot/
  instruments/        One CSV per instrument (100 files)
    AAPL.csv, MSFT.csv, ...     equities & ETFs
    EURUSD.csv, GBPUSD.csv, ... explicit FX pairs
  metadata.json       Per-instrument: type, quote_ccy, base_ccy (FX), source ticker, row count, date range
  tickers.txt         Flat list of instrument symbols, one per line
  README.md           This README document
```

## CSV schema

Every CSV has the same columns:

```
date,open,high,low,close,adj_close,volume
2018-01-02,170.16,172.30,169.26,172.26,167.94,25555900
...
```

- `date` — ISO calendar date, business days only.
- `open/high/low/close` — daily [OHLC](https://en.wikipedia.org/wiki/Open-high-low-close_chart).
- `adj_close` — split- and dividend-adjusted close (equities/ETFs). For FX, equal to `close`.
- `volume` — share volume (equities/ETFs). Empty for FX.

The series are sorted ascending by date, contain no duplicates, and have float values formatted at 6 decimal places for diff stability.


## FX symbol convention

FX symbols in the snapshot are six-letter `<BASE><QUOTE>` strings:

- `EURUSD` — 1 EUR in USD.
- `GBPUSD` — 1 GBP in USD.
- `USDJPY` — 1 USD in JPY.
- `USDCHF` — 1 USD in CHF.
- ... and so on.

The `metadata.json` entry for each FX pair makes this explicit:

```json
{ "symbol": "USDJPY", "type": "fx", "base_ccy": "USD", "quote_ccy": "JPY", ... }
```

To convert between two non-USD currencies you'll need to derive the cross rate from the available USD-base pairs. Use the same `as-of` date for both legs.


## Quote currencies

Every equity and ETF in this snapshot is USD-quoted. The variety in `quote_ccy` lives in the metadata file plus the cross-currency request via the REST API.
