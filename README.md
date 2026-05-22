# FX Price Service

Spring Boot REST API serving historical FX/equity price data from CSV snapshots.

## Start

```bash
cd fx-service && ./gradlew bootRun
```

Service starts on `http://localhost:8080`. Data loaded from `../requirements/candidate_exam/snapshot` (relative to `fx-service/`). On first startup, a `store/` directory is created automatically in the project root to hold binary mapped files — no manual setup required.

## Endpoints

### 1. Point lookup (as-of semantics, optional FX conversion)

`GET /api/prices/{instrument}?date=YYYY-MM-DD[&currency=XXX]`

Returns the most recent close on or before `date`. If `currency` differs from the instrument's native currency, applies FX conversion (cross-rates via USD when no direct pair exists).

```bash
# Native currency
curl "http://localhost:8080/api/prices/AAPL?date=2024-01-15"

# FX-converted (operation 3)
curl "http://localhost:8080/api/prices/AAPL?date=2024-01-15&currency=EUR"
```

### 2. Range lookup

`GET /api/prices/{instrument}/range?from=YYYY-MM-DD&to=YYYY-MM-DD`

Returns all actual trading-day closes in `[from, to]`. Non-trading days are absent from the result.

```bash
curl "http://localhost:8080/api/prices/MSFT/range?from=2024-01-01&to=2024-01-31"
```

### 3. Bulk as-of lookup

`POST /api/prices/bulk`

Body: `{"instruments": [...], "dates": [...]}`. Returns the full cross product — one entry per (instrument, date) pair, using as-of semantics per cell. Unknown instruments and dates before any available data return a null close with an error message.

```bash
curl -X POST "http://localhost:8080/api/prices/bulk" \
  -H "Content-Type: application/json" \
  -d '{"instruments":["AAPL","MSFT"],"dates":["2024-01-15","2024-02-15"]}'
```

### Other

| Method | Path | Description |
|--------|------|-------------|
| `GET` | `/api/prices` | List all known instruments |
| `POST` | `/api/prices/reload` | Reload CSV data from disk (idempotent) |

## Key behaviours

- **As-of semantics**: point and bulk lookups return the most recent close on or before the requested date (handles weekends, holidays, data gaps).
- **FX cross-rates**: all FX pairs are USD-anchored; non-USD pairs are derived as `toUSD(source) × fromUSD(target)`.
- **Memory**: data stored as primitive `int[]`/`double[]` (~12 bytes/record). Production scale-out path: memory-mapped binary files with only the date index in heap.
- **Unknown instrument** → 404. **No data before earliest record** → 404. **Invalid parameters** → 400.

## Tests

```bash
cd fx-service && ./gradlew test
```
