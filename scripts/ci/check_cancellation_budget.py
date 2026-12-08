#!/usr/bin/env python3
"""Freeze the CancellationException-swallow backlog; fail when it grows.

Greptile's #1 recurring P1 in this repo is cancellation/lifecycle: a
`catch (e: Exception)` or `runCatching` inside a suspend/coroutine scope that
swallows `CancellationException` keeps work alive (or reports failure) after
the scope is cancelled. 335 catch sites and 140 runCatching-in-scope uses
existed on `github/main` 2026-11-30; with all production source sets (main,
build types, flavors) that is 342 / 146 (measured 2026-12-01); the
chain-aware, literal-aware detector measures 312 / 133 (measured 2026-12-06).

This is a ratchet, not a detekt rule: the heuristic below is deliberately
conservative (it only counts, never auto-fails a specific line as "fixed"), so
it can land without a 300-entry baseline. The budget must only go DOWN — when
a cleanup lands, lower the constant in the same commit. A real
`CancellationRethrow` detekt rule can replace this once the backlog is small.

Fix shape: a dedicated rethrow block directly before the general one **in the
same catch chain** —
`catch (e: CancellationException) { throw e }` then `catch (e: Exception) {...}`
— or catch only the specific exception types the call can throw. A CE rethrow
belonging to a different `try` cannot vouch for a general catch. Do NOT use an
`if (e is CancellationException) throw e` guard inside a general catch:
detekt's `InstanceOfCheckForException` rejects that form for new code (legacy
sites are baselined, and this ratchet still counts them as compliant).

Comments and string/char literals are blanked before counting, so no site can
vouch for compliance — or claim a coroutine scope — by text alone.
"""

import os
import pathlib
import re
import sys

MODULES = [
    "app",
    "ui",
    "data",
    "domain",
    "rns-api",
    "rns-host",
    "rns-ipc",
    "rns-stats",
    "rns-backend-kt",
    "rns-backend-py",
]

CATCH_BUDGET = int(os.environ.get("CATCH_BUDGET", "312"))
RUNCATCHING_BUDGET = int(os.environ.get("RUNCATCHING_BUDGET", "133"))

SCOPE = re.compile(r"suspend fun |\blaunch\s*[({]|\basync\s*[({]")
RUN_CATCHING = re.compile(r"\brunCatching\b")
CATCH_HEAD = re.compile(r"catch\s*\(\s*\w+\s*:\s*(?P<type>[\w.]+)\s*\)\s*\{")


def kt_files(base="."):
    """Kotlin files of every production source set.

    Covers `main`, build-type sets (`debug`) and flavor sets
    (`sentry`/`noSentry`, `kotlinBackend`/`pythonBackend`) - flavor code
    ships and carries the same cancellation hazards. Unit and instrumented
    test sets (`test*`, `androidTest*`) are excluded.
    """
    for module in MODULES:
        src = pathlib.Path(base, module, "src")
        if not src.is_dir():
            continue
        for source_set in sorted(p for p in src.iterdir() if p.is_dir()):
            name = source_set.name
            if name.startswith("test") or name.startswith("androidTest"):
                continue
            for dirpath, _dirnames, filenames in os.walk(source_set):
                if "/build" in dirpath or "/generated" in dirpath:
                    continue
                for fname in filenames:
                    if fname.endswith(".kt"):
                        yield pathlib.Path(dirpath, fname)


def scopes(lines):
    """Return (start, end) line ranges of suspend fun / launch / async blocks."""
    depth = []
    d = 0
    for line in lines:
        d += line.count("{") - line.count("}")
        depth.append(d)

    spans = []
    for i, line in enumerate(lines):
        if not SCOPE.search(line) or "{" not in line:
            continue
        base = depth[i] - 1
        end = next((j for j in range(i, len(lines)) if depth[j] == base), len(lines) - 1)
        spans.append((i, end))
    return spans

def _string_end(text, k):
    """Index after the closing quote of the literal starting at k.

    Skips `${...}` template expressions (they may contain quotes), so a
    nested string inside a template does not end the outer literal early."""
    n = len(text)
    if text.startswith('"""', k):
        j = k + 3
        while j < n:
            if text.startswith('"""', j):
                return j + 3
            if text.startswith("${", j):
                j = _template_end(text, j + 2)
            else:
                j += 1
        return n
    j = k + 1
    while j < n:
        c = text[j]
        if c == "\\":
            j += 2
        elif text.startswith("${", j):
            j = _template_end(text, j + 2)
        elif c == '"':
            return j + 1
        else:
            j += 1
    return n


def _template_end(text, k):
    """Index after the `}` closing the template expression opened at k-2.

    Tracks nested braces, skips nested string/char literals (their braces
    and quotes must not terminate the expression), and skips comments —
    a brace inside `${x /* { */}` or `${x // {\n` is comment text, not
    code, and must not keep the scan open past the real closing brace."""
    n = len(text)
    d = 1
    while k < n and d:
        if text.startswith("//", k):
            j = text.find("\n", k)
            k = n if j < 0 else j
            continue
        if text.startswith("/*", k):
            j = text.find("*/", k)
            k = n if j < 0 else j + 2
            continue
        c = text[k]
        if c == '"':
            k = _string_end(text, k)
            continue
        if c == "'":
            k += 1
            while k < n and text[k] != "'":
                k += 2 if text[k] == "\\" else 1
            k += 1
            continue
        if c == "{":
            d += 1
        elif c == "}":
            d -= 1
        k += 1
    return k


def _emit_string(text, start, end, out):
    """Blank a string literal [start, end) but keep `${...}` expressions
    visible as code (recursively blanked), length-preserving."""
    raw = text.startswith('"""', start)
    i = start + (3 if raw else 1)
    close = end - (3 if raw else 1)
    seg = i
    while i < close:
        if not raw and text[i] == "\\":
            i += 2
            continue
        if text.startswith("${", i):
            e = _template_end(text, i + 2)
            if e > close:
                break  # unterminated template: the rest is literal text
            out.append(re.sub(r"\S", " ", text[seg:i]))
            out.append("${")
            out.append(_blank_noise(text[i + 2 : e - 1]))
            out.append("}")
            i = e
            seg = i
        else:
            i += 1
    out.append(re.sub(r"\S", " ", text[seg:close]))


def _blank_noise(text):
    """Length-preserving blanking of comments AND string/char literals.

    Comments never split a catch chain (a `//` inside "https://…" must not
    blank the code that follows it, and vice versa), and literal text never
    vouches for compliance: a `throw`, a `CancellationException` mention, or
    a whole `catch (...) {` head inside a string or comment is text, not
    code. Kotlin string-template expressions `${...}` ARE code and stay
    visible (recursively blanked). Newlines and other whitespace are
    preserved so line indices stay valid."""
    out = []
    i = 0
    n = len(text)
    while i < n:
        ch = text[i]
        if ch == '"':
            j = _string_end(text, i)
            _emit_string(text, i, j, out)
            i = j
        elif ch == "'":
            j = i + 1
            while j < n:
                if text[j] == "\\":
                    j += 2
                elif text[j] == "'":
                    j += 1
                    break
                else:
                    j += 1
            out.append(re.sub(r"\S", " ", text[i:j]))
            i = j
        elif text.startswith("//", i):
            j = text.find("\n", i)
            j = n if j < 0 else j
            out.append(" " * (j - i))
            i = j
        elif text.startswith("/*", i):
            j = text.find("*/", i)
            j = n if j < 0 else j + 2
            out.append(re.sub(r"\S", " ", text[i:j]))
            i = j
        else:
            out.append(ch)
            i += 1
    return "".join(out)


def _catch_blocks(text):
    """Brace-matched catch blocks grouped into per-`try` catch chains.

    Comments and literals are blanked first so they never split a chain and
    never create phantom blocks. Two blocks join a chain when, at the same
    brace depth, nothing but whitespace/comments separates the previous block's
    closing brace from the next `catch` keyword. Nested catches (deeper) cannot
    break a chain; any code in between (a new `try`) starts one — a CE rethrow
    vouches for its own try only.
    """
    stripped = _blank_noise(text)

    depth = 0
    pos = 0
    depth_of = {}
    for m in CATCH_HEAD.finditer(stripped):
        seg = stripped[pos : m.start()]
        depth += seg.count("{") - seg.count("}")
        depth_of[m.start()] = depth
        pos = m.start()

    blocks = []
    for m in CATCH_HEAD.finditer(stripped):
        j = stripped.find("{", m.end() - 1)
        if j < 0 or stripped[m.end() : j].strip():
            continue
        d, k = 1, j + 1
        n = len(stripped)
        while k < n and d:
            ch = stripped[k]
            if ch == "{":
                d += 1
            elif ch == "}":
                d -= 1
            k += 1
        blocks.append(
            {
                "kw": m.start(),
                "type": m.group("type"),
                "body": stripped[j + 1 : k - 1],
                "end": k,
                "depth": depth_of[m.start()],
            }
        )

    last_at: dict[int, dict] = {}
    cid = -1
    for b in blocks:
        prev = last_at.get(b["depth"])
        if prev is not None and not stripped[prev["end"] : b["kw"]].strip():
            b["chain"] = prev["chain"]
        else:
            cid += 1
            b["chain"] = cid
        last_at[b["depth"]] = b
    return blocks


def _compliant(block, blocks):
    """True when the generic catch properly yields cancellation.

    Accepted shapes (both detekt-compatible):
    - a `throw` in the catch body (legacy baselined style, including the
      `if (e is CancellationException) throw e` guard), or
    - a rethrowing `catch (x: CancellationException)` — qualified or not —
      earlier in the SAME catch chain, the shape detekt's
      `InstanceOfCheckForException` requires for new code.

    Bodies are blanked text: a `throw` or `CancellationException` written in a
    comment or string literal does not vouch.
    """
    body = block["body"]
    if re.search(r"\bthrow\b", body):
        return True
    return any(
        a is not block
        and a["chain"] == block["chain"]
        and a["kw"] < block["kw"]
        and a["type"].endswith("CancellationException")
        and re.search(r"\bthrow\b", a["body"])
        for a in blocks
    )
 
 
def analyze(lines):
    """Count (swallowed catches, runCatching calls) inside coroutine scopes.

    Scopes, catch bodies, and runCatching sites are all evaluated on the
    blanked text, so string/comment content can neither open a scope, create
    a catch block, vouch for a swallow, nor register as a runCatching use."""
    text = _blank_noise("\n".join(lines))
    blanked = text.split("\n")
    spans = scopes(blanked)
    if not spans:
        return 0, 0

    def in_scope(idx):
        return any(a <= idx <= b for a, b in spans)

    blocks = _catch_blocks(text)
    catches = sum(
        1
        for b in blocks
        if b["type"] in ("Exception", "Throwable")
        and in_scope(text.count("\n", 0, b["kw"]))
        and not _compliant(b, blocks)
    )

    run_catching = sum(
        1 for i, line in enumerate(blanked) if RUN_CATCHING.search(line) and in_scope(i)
    )
    return catches, run_catching


def within_budget(catches, run_catching, catch_budget=CATCH_BUDGET, run_catching_budget=RUNCATCHING_BUDGET):
    return catches <= catch_budget and run_catching <= run_catching_budget


def main() -> int:
    catches = 0
    run_catching = 0
    catch_hotspots = []

    for path in kt_files():
        lines = path.read_text(encoding="utf-8", errors="replace").splitlines()
        file_catches, file_run_catching = analyze(lines)
        catches += file_catches
        run_catching += file_run_catching
        if file_catches + file_run_catching:
            catch_hotspots.append((file_catches + file_run_catching, str(path)))

    print(f"cancellation-swallow catch sites: {catches} (budget {CATCH_BUDGET})")
    print(f"runCatching in coroutine scopes: {run_catching} (budget {RUNCATCHING_BUDGET})")
    print("worst files:")
    for hits, path in sorted(catch_hotspots, reverse=True)[:8]:
        print(f"  {hits:3d} {path}")

    if not within_budget(catches, run_catching):
        print("::error::Cancellation-swallow backlog grew past the frozen budget")
        print("Rethrow CancellationException (or catch specific types) in new coroutine code.")
        return 1

    print("✓ cancellation-swallow budget OK")
    return 0


if __name__ == "__main__":
    sys.exit(main())
