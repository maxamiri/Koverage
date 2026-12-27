# Building and running

Needs JDK 21 and Python 3 (`toolchain.md`). Gradle runs in `kotlin/`; **file names in `--args` are
relative to the repository root.**

```sh
cd kotlin
./gradlew build                      # compile, style check, tests

# 1. write a trace: 5 vehicles, 5000 x 5000 m, 600 s, radius 50 m, 5 to 15 m/s, seed 42
./gradlew -q traceGen --args="--line '5,5000,5000,600,50,RandomWaypoint,5,15,0,42,-1,' --out /tmp/x.kvt"

# 2. calculate the coverage
./gradlew -q core --args="--trace /tmp/x.kvt --area 5000x5000 --radius-m 50 --history -1 --out /tmp/x"

# or a whole series of runs from a configuration file
./gradlew -q driver --args="--config kotlin/simulation_configs.csv --out /tmp/out --runs 2 --seed-stride 1"
```

The configuration line is in `spec/trace-format.md` (REQ-T-10), the options of the core in
`spec/engine.md` §2, the driver in `spec/experiment-driver.md`.

## The proved core

```sh
cd rattle
bazel build //kcore:all //kcore/cli:kcorebin //kcore/sha_examples:all
```

The build checks the proofs. The program is `bazel-bin/kcore/cli/kcorebin`.
