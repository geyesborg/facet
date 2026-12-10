# Contributing to Facet

Thanks for your interest in Facet. Bug reports, fixes, and improvements are all
welcome — especially from hardware and setups we don't have on hand. A report
from a real machine we can't test on is often worth more than a guess from one
we can.

## AI-assisted contributions are welcome

Using an LLM or other AI tool to write code, investigate a bug, or draft an
issue is fine here. We do it ourselves.

What we ask in return:

- **You are responsible for what you submit.** Read it, understand it, and be
  able to explain why it does what it claims. "The model wrote it" is not an
  explanation we can review against.
- **Don't submit output you haven't verified.** If a tool suggested a root
  cause, a fix, or a measurement, check it against the actual code or a real
  run before presenting it as fact. Clearly label anything you could not
  verify.
- **Don't invent details.** Logs, version numbers, benchmark figures, and
  API behavior must come from real output, not from a model's memory.

## Everything goes through review

Every change — human-written or AI-assisted — goes through the same gate:

- **CI must be fully green.** A pull request with failing checks will not be
  merged.
- **A maintainer reviews for functional breakage**, not just style. Rendering
  code fails in ways tests don't catch, so expect questions about edge cases,
  other GPUs, other modpacks, and what happens when your change is wrong.
- **Review may ask for changes.** That's normal, not a rejection. Small,
  focused pull requests are much easier to review and land than large ones.

## Reporting issues

A good issue lets someone who doesn't have your machine reproduce or reason
about the problem. Please include:

- **Environment:** OS, GPU, driver version, Wayland or X11 (and compositor /
  scaling, if relevant), Java version, Cleanroom version, and Facet version
  or commit.
- **Modpack / mod list**, if the problem involves other mods — or say plainly
  that it reproduces with Facet alone.
- **Steps to reproduce**, and what you expected versus what happened.
- **Logs.** The full game log is more useful than an excerpt; attach it or
  link it rather than pasting thousands of lines inline.
- Screenshots or video for visual defects, if you can.

**Retesting on real hardware is especially valuable.** If we ship a fix for a
setup we can't test ourselves, a follow-up saying "fixed on my machine" — or
"still broken, here's the new log" — is what actually closes the issue.

## Pull requests

- Link the issue your change addresses, if there is one.
- **Explain the root cause**, not just the symptom. What was actually wrong,
  and why does this change fix it rather than mask it?
- **Say how you verified it, and state the limits.** Which tests ran, whether
  you ran the game, on what GPU/OS/modpack — and what you could *not* test.
  "Static review only, no NVIDIA hardware available" is a perfectly good
  answer; silently implying more coverage than you had is not.
- **Performance numbers need a source.** If you claim a speedup, include the
  scene, settings, hardware, and how it was measured, with before/after
  figures from the same setup. A number without its measurement conditions
  can't be compared to anything.
- Keep the change scoped. Unrelated cleanups belong in their own pull
  request.

## Building and testing

Building requires **JDK 25** to run Gradle (the build also uses JDK 21 for
mod compilation and JDK 8 for Minecraft preparation):

```sh
JAVA_HOME=/path/to/jdk-25 scripts/build.sh
```

The distribution jar is written to
`build-1122/build/libs/<version>/facet-forge-mc1.12.2-<version>.jar`.

CPU-side checks (no GPU required):

```sh
python3 -m unittest discover -s scripts/tests -p 'test_*.py'
python3 scripts/check_celeritas_zero.py
python3 scripts/check_agent_docs.py
```

For development setup and GPU verification procedures, see
[docs/development.md](docs/development.md) (currently in Japanese).

## License & attribution

Facet is licensed under **LGPL-3.0** (see [COPYING](COPYING) and [COPYING.LESSER](COPYING.LESSER)). All contributions must be compatible with LGPL-3.0, and any design or code referenced from external projects must have its license verified first (see [README.md](README.md)). There is no automated DCO check in CI for this repository.

## Code style

When contributing source code to the project, ensure that you make consistent use of our code style guidelines. These
guidelines are based on the [Google code style guidelines for Java](https://google.github.io/styleguide/javaguide.html),
with some minor changes, as described below.

- Use 4 spaces for indentation, not tabs. Avoid lines which exceed 120 characters.
- Avoid deeply nested conditional logic, and prefer breaking out to separate functions when possible.
    - If you are using more than three levels of indentation, you should likely consider restructuring your code.
    - Branches which are only exceptionally or very rarely taken should remain concise. When this is not possible,
      prefer breaking out to a new method (where it makes sense) as this helps the compiler better optimize the code.
- Use `this` to qualify member and field access, as it avoids some ambiguity in certain contexts.

We also provide these code styles as [EditorConfig](https://editorconfig.org/) files, which most Java IDEs will
automatically detect and make use of.

### Unsafe code

There are some additional guidelines for using unsafe code in Java, which are aimed at improving code readability and
debugging. Most developers will not need to read this section unless they are working with bindings to native libraries.

- The use of unsafe operations in general should be avoided unless strictly necessary, or where there is otherwise a
  clear performance advantage.
    - Unsafe code is often _slower_ than safe code, since the Hotspot compiler only contains basic intrinsics and is
      very pessimistic about optimizing such code.
    - Array bounds checks are almost never the bottleneck of your code. But memory layout often is, and unsafe code
      gives you explicit control over it.
- The invariants of public methods which expose unsafe operations MUST be documented.
    - An example of a safety invariant would be if passing a null pointer value or invalid array index to a method which
      uses unsafe operations would cause an invalid memory access.
    - The caller of your method should know exactly what is needed to avoid undefined or invalid behavior. 
- The invariants of unsafe methods SHOULD be checked where possible. The use of runtime checking SHOULD be configurable
  at application launch.
    - The typical way to implement these checks is to keep a `private static final boolean CHECKS = /* ... */;` field in
      the class which controls the use of runtime checking.
    - These checks can then be wrapped within an if-statement which allows them to be skipped if runtime error checking
      is disabled. This also allows the compiler to easily optimize them away.
- When plain integer types are used to store pointers to memory addresses, their variables MUST be prefixed, and a 
  comment MUST be added to indicate their underlying type.
    - For example, the declaration `int* value;` in C code would be represented as `long pValue; // int*` in Java code.
    - For chains of pointers, multiple prefixes should be used. For example, `char** strings;` in C code would become
      `long ppStrings; // char**` in Java code.

### Mixin patches

If you're adding new Mixin patches to the project, please ensure that you have created appropriate entries to disable
them in the config file. Mixins should always be self-contained and grouped into "patch sets" which are easy to isolate,
and where that is not possible, they should be placed into the "core" package.
