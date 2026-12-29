"""Cut a demo-sized slice out of IBM's HI-Small transactions.

    python scripts/slice.py HI-Small_Trans.csv HI-Small_Patterns.txt data/transfers.csv

Keeps every transfer of 60 labelled laundering attempts, up to a few ordinary transfers of each
account involved (the realistic look-alikes), and a random sample of other traffic from the same days.
"""

import csv
import random
import sys
from collections import Counter

ATTEMPTS = 60
PER_ACCOUNT = 6
BACKGROUND = 12_000


def attempts(path):
    current = None
    for line in open(path):
        if line.startswith("BEGIN"):
            current = (line.split("- ", 1)[1].split(":")[0].strip(), [])
        elif line.startswith("END"):
            yield current
            current = None
        elif current and line.strip():
            current[1].append(line.strip())


def main(transactions, patterns, out):
    rng = random.Random(7)
    found = [a for a in attempts(patterns) if a[1][0] < "2022/09/11"]
    chosen = rng.sample(found, ATTEMPTS)
    rings = {row: (i, kind) for i, (kind, rows) in enumerate(chosen, 1) for row in rows}
    involved = set()
    for row in rings:
        f = row.split(",")
        involved.update([(f[1], f[2]), (f[3], f[4])])
    used, ordinary, pool, seen = Counter(), [], [], 0
    with open(transactions) as handle:
        next(handle)
        for line in handle:
            line = line.strip()
            f = line.split(",")
            # Skip self-transfers, later days, and laundering outside the chosen attempts.
            if (f[1], f[2]) == (f[3], f[4]) or f[0] >= "2022/09/11" or line in rings or f[10] == "1":
                continue
            mine = [a for a in ((f[1], f[2]), (f[3], f[4])) if a in involved and used[a] < PER_ACCOUNT]
            if mine:
                used.update(mine)
                ordinary.append(line)
                continue
            seen += 1
            if len(pool) < BACKGROUND:
                pool.append(line)
            elif (j := rng.randrange(seen)) < BACKGROUND:
                pool[j] = line
    rows = [(line, rings.get(line, (0, ""))) for line in [*rings, *ordinary, *pool]]
    rows.sort(key=lambda r: (r[0].split(",")[0], r[0]))
    with open(out, "w", newline="") as handle:
        writer = csv.writer(handle, lineterminator="\n")
        writer.writerow("id,time,from,to,paid,paid_currency,received,received_currency,format,attempt,pattern".split(","))
        for number, (line, (attempt, kind)) in enumerate(rows, 1):
            f = line.split(",")
            writer.writerow(
                [number, f[0].replace("/", "-").replace(" ", "T"), f"{f[1]}-{f[2]}", f"{f[3]}-{f[4]}",
                 f[7], f[8], f[5], f[6], f[9], attempt, kind]
            )
    print(len(rows), "transfers,", len(rings), "in", ATTEMPTS, "attempts,", len(ordinary), "ordinary from the same accounts")


if __name__ == "__main__":
    main(*sys.argv[1:4])
