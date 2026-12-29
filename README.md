# LedgerGuard

A payment ledger that stays correct when delivery goes wrong, with a detective's board for money that moved strangely. Press one button and every transfer is sent a second time while a worker process is killed. The balances still match the source file.

![A ring of twelve accounts pinned to the board](docs/board.png)

## Run it

```
docker compose up --build
```

Open http://localhost:8080, press "Send the transfers", then "Send everything twice and kill a server".

## How it stays correct

- Transfers go through Kafka, keyed by sender. Two worker processes consume them.
- A worker writes to PostgreSQL first and tells Kafka afterwards. If it dies in between, Kafka delivers the same transfers again.
- The transfer id is a primary key, and the entries and balances change in the same database transaction. A repeat changes nothing.
- Double entry: each transfer adds up to zero in every currency. Conversions go through an exchange account.
- "Kill a server" sends SIGKILL to a real worker process, then starts a new one. It does not kill Kafka or the database.
- The check recomputes every balance from the source file in separate code and compares it with the ledger.

## The board

Three rules, fed by Redis sorted sets of who paid whom: a loop of payments that returns to its sender within 5 days, one account paying 6 or more others within 3 days, and 6 or more paying one.

On the included slice they raise 77 cases. 33 are labelled laundering in the dataset and together touch 26 of its 60 schemes. The other 44 are false alarms, and 34 schemes are missed. The slice holds far more laundering than real traffic would, so real precision would be much lower.

## Data

15,116 transfers cut from the HI-Small file of IBM's [synthetic anti money laundering transactions](https://www.kaggle.com/datasets/ealtman2019/ibm-transactions-for-anti-money-laundering-aml), shared under the [Community Data License Agreement, Sharing, 1.0](https://cdla.dev/sharing-1-0/). `scripts/slice.py` shows exactly how the slice was chosen. The labels are only used to score the rules.

## Limits

- One broker and one database. This shows safe processing, not high availability.
- Thresholds were set by hand and not tuned on held out data.
- Workers pause briefly after each batch so there is time to kill one mid-stream.

## Tests

`mvn package` runs the unit tests (Java 21). CI also starts the whole stack and runs `ci/chaos.py` against it.
