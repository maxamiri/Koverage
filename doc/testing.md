# Testing

The parts do not depend on each other. The harness needs the compiled Kotlin classes, so run
`./gradlew testClasses` first.

| What | Command | Needs |
|---|---|---|
| Kotlin tests and style | `cd kotlin && ./gradlew check` | JDK 21, Python 3 |
| Python tools | `python3 -m unittest discover -s tools -p 'test_*.py'` | Python 3 |
| The harness itself | `python3 -m unittest discover -s diffharness -p 'test_*.py'` | JDK 21, Python 3 |
| Test cases are reproducible | `python3 diffharness/make_corpus.py --check` | JDK 21, Python 3 |
| Kotlin against the expected results | `python3 diffharness/run.py --out diffharness/results/latest --jobs 4` | JDK 21, Python 3 |
| Both cores against each other | the same with `--rattle`, see `diffharness/README.md` | the built `kcorebin` |
| The proof | `cd rattle && bazel build //kcore:all //kcore/cli:kcorebin //kcore/sha_examples:all` | Rattle toolchain |
