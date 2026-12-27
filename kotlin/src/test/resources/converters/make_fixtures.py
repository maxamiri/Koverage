#!/usr/bin/env python3
"""Write the synthetic fixtures of the converter tests (`src/test/resources/converters/`).

Every file is **synthetic**: it is written here, from the formats the spec chapters describe
(BonnMotion 3.0.1 native movements file, README §7 p. 17; the `.one` file of `TheONEFile`, §7.7
p. 20; the ONE external-movement format; the two position logs of recorded-trajectories.md §2).
No BonnMotion, no the ONE and no dataset is used or downloaded, no GPL code is copied, and no
recorded vehicle data is read. The paths are a seeded
random walk on the centimetre grid and no statistical claim is made about any mobility model.

Every position written to a source file is the midpoint `(x_cm + 0.5) / 100` metres of its
quantisation interval, printed `%.3f` (see `tools/kvconvert.py`): `to_cm` of the text is
exactly `x_cm`, so a trace written back by `trace2bm.py` / `trace2one.py` has these files'
content and the round trips are byte-identical (BMC-5, ONEC-8). The BonnMotion movements file
has one waypoint at every integer second, which is what makes the trace -> `trace2bm` ->
trace round trip reproduce the same file.

Run, from anywhere:  python3 make_fixtures.py   (writes beside itself, then SHA256SUMS)
The test suite does not run this script; it reads the files and checks SHA256SUMS.
"""

from __future__ import annotations

import gzip
import hashlib
import os
import random

HERE = os.path.dirname(os.path.abspath(__file__))


def metres_text(x_cm):
    """The midpoint of the quantisation interval, `(x_cm + 0.5) / 100` m, as `%.3f`."""
    return "%.3f" % ((x_cm + 0.5) / 100.0)


def walk(seed, steps, limit_cm=50000, max_speed_cm=400):
    """A seeded random walk on the integer centimetre grid 0..limit_cm (synthetic path)."""
    rnd = random.Random(seed)
    x = rnd.randint(0, limit_cm)
    y = rnd.randint(0, limit_cm)
    vx = rnd.choice((-1, 1)) * rnd.randint(max_speed_cm // 5, max_speed_cm)
    vy = rnd.choice((-1, 1)) * rnd.randint(max_speed_cm // 5, max_speed_cm)
    positions = []
    for _ in range(steps):
        positions.append((x, y))
        x += vx
        y += vy
        if x < 0:
            x, vx = -x, -vx
        elif x > limit_cm:
            x, vx = 2 * limit_cm - x, -vx
        if y < 0:
            y, vy = -y, -vy
        elif y > limit_cm:
            y, vy = 2 * limit_cm - y, -vy
        x = min(max(x, 0), limit_cm)
        y = min(max(y, 0), limit_cm)
    return positions


def write(name, text, binary=False):
    path = os.path.join(HERE, name)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    if binary:
        with open(path, "wb") as fh:
            fh.write(text)
    else:
        with open(path, "w", encoding="ascii", newline="\n") as fh:
            fh.write(text)
    return path


def main():
    # --- BonnMotion: 5 nodes, 60 s, 500x500, one waypoint at every integer second t = 0..60
    movements_lines = []
    for node in range(5):
        positions = walk(4200 + node, 61)
        waypoints = ["%d %s %s" % (t, metres_text(x_cm), metres_text(y_cm))
                     for t, (x_cm, y_cm) in enumerate(positions)]
        movements_lines.append(" ".join(waypoints))
    movements = "\n".join(movements_lines) + "\n"
    write("bm_rwp5_60.movements.gz",
          gzip.compress(movements.encode("ascii"), compresslevel=9, mtime=0), binary=True)

    write("bm_rwp5_60.params",
          "# Synthetic .params of the S6 fixtures (written by make_fixtures.py).\n"
          "# Not a BonnMotion 3.0.1 output; the keys are the ones bonnmotion2trace.py reads.\n"
          "mobilityModel=RandomWaypoint\n"
          "x=500\n"
          "y=500\n"
          "duration=60\n"
          "randomSeed=42\n"
          "minSpeed=1\n"
          "maxSpeed=5\n")

    # CV2: one node, waypoints (0,0,0), (10,100,0), (20,100,50), area 100x100, duration 20
    write("bm_interp_1node.movements", "0 0 0 10 100 0 20 100 50\n")

    # CV4: the .one of TheONEFile for the same 5 nodes, t = 0..59
    bm_walks = [walk(4200 + node, 61) for node in range(5)]
    one_lines = ["0.0 60.0 0.0 500.0 0.0 500.0"]
    for t in range(60):
        for node in range(5):
            x_cm, y_cm = bm_walks[node][t]
            one_lines.append("%d %d %s %s" % (t, node, metres_text(x_cm), metres_text(y_cm)))
    write("bm_rwp5_60.one", "\n".join(one_lines) + "\n")

    # CV3: the ONE external-movement file, header `0 60 0 500 0 500`, 5 ids, 61 samples
    one_txt = ["0 60 0 500 0 500"]
    walks = [walk(5200 + node, 61) for node in range(5)]
    for t in range(61):
        for node in range(5):
            x_cm, y_cm = walks[node][t]
            one_txt.append("%d %d %s %s" % (t, node, metres_text(x_cm), metres_text(y_cm)))
    write("one_5nodes_60s.txt", "\n".join(one_txt) + "\n")

    # CV5: the same 3-device, 5-step data as csv and as a koverage-log
    data = []
    starts = [(10.5, 20.25), (100.0, 40.5), (250.75, 300.5)]
    for step in range(5):
        for device, (x0, y0) in enumerate(starts):
            data.append((device, step + 1, x0 + step, y0 + step))
    csv_lines = ["id,t,x_m,y_m"]
    log_lines = ["id,t,x,y"]
    for device, t, x, y in data:
        csv_lines.append("%d,%d,%s,%s" % (device, t, x, y))
        log_lines.append("%d,%d,%s,%s" % (device, t, x, y))
    write("real_cv5.csv", "\n".join(csv_lines) + "\n")
    write("real_cv5.log", "\n".join(log_lines) + "\n")

    # CV6 and the other rejected inputs
    write("errors/bm_3d.movements", "0 0 0 0 10 100 0 0\n")
    write("errors/one_gap2s.txt",
          "# 1 id, 3 samples at a 2-s interval (synthetic)\n"
          "0 4 0 100 0 100\n"
          "0 0 10.005 20.005\n"
          "2 0 12.005 22.005\n"
          "4 0 14.005 24.005\n")
    write("errors/one_badid.txt",
          "# the id of the last sample is not an integer (synthetic)\n"
          "0 2 0 100 0 100\n"
          "0 0 10.005 20.005\n"
          "1 0 11.005 21.005\n"
          "2 b 12.005 22.005\n")
    write("errors/real_missing_row.csv",
          "id,t,x_m,y_m\n"
          "0,1,10.5,20.25\n"
          "1,1,100.0,40.5\n"
          "0,2,11.5,21.25\n"
          "1,2,101.0,41.5\n"
          "0,3,12.5,22.25\n")
    write("errors/real_gap.csv",
          "id,t,x_m,y_m\n"
          "0,1,10.5,20.25\n"
          "0,2,11.5,21.25\n"
          "0,4,13.5,23.25\n"
          "0,5,14.5,24.25\n")
    write("errors/real_neg.csv",
          "id,t,x_m,y_m\n"
          "0,1,-1.5,20.25\n"
          "0,2,11.5,21.25\n")
    write("errors/real_badid.log",
          "id,t,x,y\n"
          "0,1,10.5,20.25\n"
          "1,1,100.0,40.5\n"
          "3,1,250.75,300.5\n"
          "0,2,11.5,21.25\n"
          "1,2,101.0,41.5\n"
          "3,2,251.75,301.5\n")
    write("errors/real_dup.csv",
          "id,t,x_m,y_m\n"
          "0,1,10.5,20.25\n"
          "0,1,10.6,20.35\n"
          "0,2,11.5,21.25\n")

    # --- SHA256SUMS (sha256sum format: "<hex>  <name>", names relative to this directory)
    skip = {"SHA256SUMS", "README.md", "make_fixtures.py"}
    names = []
    for dirpath, _dirs, files in os.walk(HERE):
        for name in files:
            rel = os.path.relpath(os.path.join(dirpath, name), HERE).replace(os.sep, "/")
            if rel in skip:
                continue
            names.append(rel)
    names.sort()
    lines = []
    for rel in names:
        with open(os.path.join(HERE, rel), "rb") as fh:
            digest = hashlib.sha256(fh.read()).hexdigest()
        lines.append("%s  %s" % (digest, rel))
    with open(os.path.join(HERE, "SHA256SUMS"), "w", encoding="ascii", newline="\n") as fh:
        fh.write("\n".join(lines) + "\n")
    print("wrote %d fixture files, SHA256SUMS with %d entries" % (len(names), len(lines)))


if __name__ == "__main__":
    main()
