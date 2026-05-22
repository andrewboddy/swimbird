# Take-Home Exercise — Price & FX Lookup Service

## Context

You're building the core of a price service used across our trading and analytics stack.

Downstream consumers — profit-and-loss calculations, risk systems, reporting, the front-end — need to look up the price of an instrument at a specific point in time, pull ranges of history, and often want the result expressed in a currency other than the one the instrument is natively priced in.

Your job is to design and implement an HTTP service that does this correctly. The focus is on the storage, retrieval, and presentation of daily time-series price data and the handling of cross-currency conversion.

---

## What this exercise is for

A note on the spirit of this before you start. We are not looking for a polished product. We are looking to understand how you approach a problem, what you reason about, what you choose not to do, and how you work with AI tools. The most valuable part of this process is the discussion that follows — the code is a vehicle for that conversation, not the deliverable itself. Build something you can defend and explain, end to end.

---

## A note on terminology

You don't need a finance background for this exercise. A short glossary of the domain terms used below:

* **Instrument** — anything you can look up a price for. In this exercise that's a stock, an ETF (a fund that trades like a stock), or an FX pair.

* **Close** — the price of an instrument at the end of a trading day. Each row in the data is one day's close (plus open/high/low and a volume figure).

* **Trading day** — a weekday when markets are open. Weekends and public holidays are non-trading days and have no data.

* **Quote currency** — the currency a price is expressed in. AAPL is USD-quoted: its prices are in dollars.

* **FX pair** — a price for one currency in terms of another. `EURUSD` means "1 EUR in USD"; if `EURUSD = 1.10`, one euro buys 1.10 dollars. The FX naming convention used in the snapshot is documented in `snapshot/README.md`.

* **Cross-rate** — a derived rate between two currencies when no direct pair is available. If you need JPY-to-GBP and only have `USDJPY` and `GBPUSD`, you combine them to get the cross-rate.

* **As-of lookup** — "give me the price as of date X." If X is a non-trading day or there's a gap in the data, the answer is the most recent available close prior to X. This is the standard way price lookups work in finance, because consumers ask questions like "what was AAPL worth last Sunday?" and expect a sensible answer rather than an error.

---

## What to build

An HTTP service that exposes four operations against the included data snapshot. Wire format is JSON. You decide the URL shapes, parameter placement (query vs path vs body), status codes, and response shapes; we'll discuss those choices in the follow-up.

Submit a short note describing your endpoint URLs so we can point our test suite at them (see Deliverables).

## The four operations

1. **Point lookup.** Given an instrument and a date, return the close on that date. If the date is a non-trading day or there's a gap in the data, return the most recent available close prior to the requested date (as-of semantics).

2. **Range lookup.** Given an instrument and a date window, return the close series over that window.

3. **FX-converted point lookup.** Given an instrument, a date, and a target currency, return the price expressed in the target currency, using the FX rate as of the same date. This must work even when the direct FX pair isn't present in the snapshot — for example, converting a JPY-quoted price to GBP when only USD-base pairs are stored. You decide how to derive the cross-rate.

4. **Bulk lookup.** Given a list of instruments and a list of dates, return the as-of close for every combination — the full cross product. Typical request sizes are 100 to 500+ returned tuples (e.g. 5 instruments × 100 dates, 50 instruments × 12 month-ends). Your implementation should treat this as a bulk operation, not a nested loop over the point endpoint; we expect the bulk path to be meaningfully faster than calling the point endpoint repeatedly, and we'll be measuring that.

---

## Data

The repository includes a frozen snapshot under `snapshot/`. Use it as your single source of truth — do not fetch live data during the test. Read `snapshot/README.md` before you start; the FX naming convention and CSV schema are documented there so you don't waste time on parsing.

The included snapshot contains 100 instruments: 80 USD-quoted US large-caps, 10 USD-quoted international ETFs, and 10 FX pairs all relative to USD (EUR, GBP, JPY, CHF, AUD, CAD, SEK, NOK, NZD, SGD). Every instrument has at least 5 years of daily history.

Treat the file layout and schema documented in `snapshot/README.md` as the contract, not the specific symbols included. We may evaluate your service against a different snapshot — more instruments, different tickers, longer history — following the same format. Your service should handle that without code changes.

---

## Functional requirements

* All operations behave correctly across weekends, holidays, and gaps in the data.
* Reload from the snapshot is idempotent.
* The service starts and is ready to serve requests cleanly with no external dependencies. We should be able to start it with one command on a developer laptop.

---

## Constraints and expectations

These shape the design problem and are not implementation hints.

* **The production dataset is many times larger than this snapshot — large enough that it does not fit comfortably in a single service's working memory.** The included snapshot is small for testing convenience. Design as if the real one is not. Try to keep memory consumption as low as reasonably possible.

* No external database or hosted service. Local files are fine; one-command startup.

* We will measure correctness across edge cases and observe performance and memory characteristics under load. Performance is informational; correctness is what we score.

* AI assistants are encouraged. In the live session, we'll ask you to explain and modify the code in front of us, so be ready to defend every decision.
## Deliverables

A repository (zip or git URL) containing:

1. **Working code** in any mainstream language (Python, Go, Rust, Java, TypeScript, C#, ...).

2. **Run instructions.** One short file (text or markdown is fine) telling us how to start your service in one command, and listing your endpoints — HTTP verb, URL, expected parameters, and one example request per operation. This is what our test suite reads to find your endpoints; keep it precise.

3. **Tests** of your own choosing exercising the behaviour you consider non-obvious.

4. **If you submit a partial solution,** please add a short note describing what's complete, what isn't, and what you would do next. A partial submission with honest framing is a stronger signal than a stretched one without it.

---

## Time budget

Plan for roughly **4 hours**. We expect you to use AI assistance and the budget is calibrated for that. It's a recommendation, not a hard cap, but if you're spending significantly more than 4 hours, stop and submit what you have — prioritisation under a real time budget is part of what we're evaluating, and an over-built solution discriminates less than a focused one.

---

## Live session

A 60–90 minute follow-up will be scheduled. You'll walk us through your design, we'll ask why on the decisions visible in your code, and you'll complete a short extension with the code in front of you. No preparation needed beyond your solution itself.
