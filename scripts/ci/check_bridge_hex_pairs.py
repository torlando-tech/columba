#!/usr/bin/env python3
"""Structural gate for private Python/JVM callback payload contracts.

Pairs Python AST producer-field evidence in `event_bridge.py` with the Kotlin
PSI consumer inventory written by `BridgeContractMain` (``--manifest``). The
rule bans hex encode -> decode pairs in private byte-only callbacks:

  * a callback consumer that decodes a field with `dictBytes` (HEX_DECODE) must
    not receive `_hex(...)`/JSON text from Python;
  * a callback consumer that reads direct bytes (`announceBytes`,
    `deliveryBytes`, `toJava(ByteArray::class.java)`) must receive a direct
    byte snapshot, not hex text;
  * a direct-byte producer must not be consumed as text/scalar;
  * hex text sent to a TEXT consumer and JSON text sent to a TEXT consumer are
    modeled separately and remain allowed (persistent keys, logs, JSON maps).

It also checks that every `on_*` callback parameter on
`register_callbacks` / `attach_lxmessage_callbacks` has a matching Kotlin
binding row, so a newly registered callback cannot escape classification.
"""

from __future__ import annotations

import ast
import pathlib
import sys
from dataclasses import dataclass, field
from typing import Iterable


MANIFEST_HEADER = [
    "record_type",
    "callback",
    "handler_or_site",
    "field_or_argument_index",
    "consumer_kind",
    "file",
    "line",
    "ownership_path",
]

HEX_ENCODE = "HEX_ENCODE"
DIRECT_BYTES = "DIRECT_BYTES"
JSON_TEXT = "JSON_TEXT"
TEXT = "TEXT"
SCALAR = "SCALAR"
UNCLASSIFIED = "UNCLASSIFIED"


@dataclass(frozen=True)
class ConsumerRow:
    callback: str
    handler: str
    field: str
    kind: str
    file: str
    line: int
    owner: str


@dataclass(frozen=True)
class BindingRow:
    callback: str
    call_site: str
    argument_index: int
    file: str
    line: int
    owner: str


@dataclass(frozen=True)
class GateFinding:
    code: str
    callback: str
    field: str
    line: int
    message: str


@dataclass
class GateResult:
    findings: list[GateFinding] = field(default_factory=list)
    consumers: list[ConsumerRow] = field(default_factory=list)
    bindings: list[BindingRow] = field(default_factory=list)
    emit_inventory: list[str] = field(default_factory=list)


@dataclass(frozen=True)
class EmitContract:
    callback: str | None
    fields: dict[str, str]
    raw_payload: bool
    raw_kind: str | None
    field_names: frozenset[str]
    line: int


def _parse_manifest_rows(manifest_path: pathlib.Path) -> tuple[list[ConsumerRow], list[BindingRow]]:
    if not manifest_path.is_file():
        raise FileNotFoundError(
            f"manifest missing: {manifest_path} — run :detekt-rules:bridgeContractDump first"
        )
    lines = manifest_path.read_text().splitlines()
    if not lines:
        raise ValueError(f"manifest is empty: {manifest_path}")
    header = lines[0].split("\t")
    if header != MANIFEST_HEADER:
        raise ValueError(
            f"manifest header drift in {manifest_path}: got {header!r}, expected {MANIFEST_HEADER!r}"
        )
    consumers: list[ConsumerRow] = []
    bindings: list[BindingRow] = []
    for raw in lines[1:]:
        if not raw.strip():
            continue
        parts = raw.split("\t")
        if len(parts) != len(MANIFEST_HEADER):
            raise ValueError(f"malformed manifest row: {raw!r}")
        record_type, callback, handler_or_site, value, kind, file, line, owner = parts
        if record_type == "consumer":
            consumers.append(ConsumerRow(callback, handler_or_site, value, kind, file, int(line), owner))
        elif record_type == "binding":
            bindings.append(BindingRow(callback, handler_or_site, int(value), file, int(line), owner))
        else:
            raise ValueError(f"unknown manifest record_type: {record_type!r}")
    return consumers, bindings


def _function_defs(tree: ast.AST) -> dict[str, ast.FunctionDef]:
    definitions: dict[str, ast.FunctionDef] = {}
    for node in ast.walk(tree):
        if isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef)):
            definitions.setdefault(node.name, node)
    return definitions


def _parent_map(tree: ast.AST) -> dict[ast.AST, ast.AST]:
    parents: dict[ast.AST, ast.AST] = {}
    for node in ast.walk(tree):
        for child in ast.iter_child_nodes(node):
            parents[child] = node
    return parents


def _enclosing_functions(node: ast.AST, parents: dict[ast.AST, ast.AST]) -> list[ast.FunctionDef]:
    chain: list[ast.FunctionDef] = []
    cur = parents.get(node)
    while cur is not None:
        if isinstance(cur, (ast.FunctionDef, ast.AsyncFunctionDef)):
            chain.append(cur)
        cur = parents.get(cur)
    return chain


def _literal_string(node: ast.AST | None) -> str | None:
    if isinstance(node, ast.Constant) and isinstance(node.value, str):
        return node.value
    return None


def _call_name(node: ast.Call) -> str | None:
    if isinstance(node.func, ast.Name):
        return node.func.id
    if isinstance(node.func, ast.Attribute):
        return node.func.attr
    return None


def _assignments(
    tree: ast.AST,
    parents: dict[ast.AST, ast.AST],
    func_chain: list[ast.FunctionDef],
    before_line: int,
) -> dict[str, list[tuple[int, ast.AST]]]:
    """Collect simple Name assignments visible at an emit call.

    Includes module-level assignments and assignments in the enclosing function
    chain (including nested closures), ordered by line so the last assignment
    before the emit wins. Tuple unpack assignments are recorded individually.
    """
    visible_nodes: list[ast.AST] = list(tree.body)
    for fn in reversed(func_chain):
        visible_nodes.append(fn)
    result: dict[str, list[tuple[int, ast.AST]]] = {}
    seen_nodes: set[int] = set()
    stack: list[ast.AST] = list(visible_nodes)
    while stack:
        node = stack.pop()
        if id(node) in seen_nodes:
            continue
        seen_nodes.add(id(node))
        if isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef)) and node not in func_chain:
            # Do not descend into unrelated sibling functions.
            continue
        if isinstance(node, ast.Assign) and node.lineno < before_line:
            for target in node.targets:
                if isinstance(target, ast.Name):
                    result.setdefault(target.id, []).append((node.lineno, node.value))
                elif isinstance(target, (ast.Tuple, ast.List)):
                    elements = node.value.elts if isinstance(node.value, (ast.Tuple, ast.List)) else []
                    if len(elements) == len(target.elts):
                        for name_target, value_expr in zip(target.elts, elements):
                            if isinstance(name_target, ast.Name):
                                result.setdefault(name_target.id, []).append((node.lineno, value_expr))
        elif isinstance(node, (ast.If, ast.For, ast.While, ast.Try, ast.With)):
            stack.extend(ast.iter_child_nodes(node))
        elif isinstance(node, ast.FunctionDef) and node in func_chain:
            stack.extend(node.body)
        else:
            stack.extend(ast.iter_child_nodes(node))
    for values in result.values():
        values.sort(key=lambda pair: pair[0])
    return result


def _snapshot_annotations(tree: ast.AST) -> dict[str, str]:
    """Infer direct-byte parameters/unpacked names structurally from snapshots.

    For `_dispatch_announce`, byte parameters arrive from the snapshot tuple
    queued by `_enqueue_announce`, and `identity_hash`/`public_key` are unpacked
    from `_snapshot_announce_identity`'s tuple. We derive both from the tuple
    expressions' `_snapshot_bytes` evidence rather than from field names.
    """
    annotations: dict[str, str] = {}
    funcs = _function_defs(tree)

    # identity snapshot tuple: positions 1 and 2 derived from _snapshot_bytes.
    snap_identity = funcs.get("_snapshot_announce_identity")
    identity_direct_positions: set[int] = set()
    if snap_identity is not None:
        parents = _parent_map(tree)
        local = _assignments(tree, parents, [snap_identity], 10**9)
        for node in ast.walk(snap_identity):
            if isinstance(node, ast.Return) and isinstance(node.value, (ast.Tuple, ast.List)):
                for index, expr in enumerate(node.value.elts):
                    kind = _classify_expr(expr, local, snap_identity, 10**9)
                    if kind == DIRECT_BYTES:
                        identity_direct_positions.add(index)

    # queue tuple positions from `_enqueue_announce` put_nowait tuple literal.
    enqueue = funcs.get("_enqueue_announce")
    queue_direct_positions: set[int] = set()
    if enqueue is not None:
        parents = _parent_map(tree)
        local = _assignments(tree, parents, [enqueue], 10**9)
        for node in ast.walk(enqueue):
            if isinstance(node, ast.Call):
                name = _call_name(node)
                if name in ("put_nowait", "put") and node.args:
                    first = node.args[0]
                    if isinstance(first, (ast.Tuple, ast.List)):
                        for index, expr in enumerate(first.elts):
                            if _classify_expr(expr, local, enqueue, 10**9) == DIRECT_BYTES:
                                queue_direct_positions.add(index)

    dispatch = funcs.get("_dispatch_announce")
    if dispatch is not None:
        params = dispatch.args.args
        for index in queue_direct_positions:
            if index < len(params):
                annotations[params[index].arg] = DIRECT_BYTES
        parents = _parent_map(tree)
        local = _assignments(tree, parents, [dispatch], 10**9)
        for node in ast.walk(dispatch):
            if isinstance(node, ast.Assign) and isinstance(node.value, ast.Name):
                if node.value.id == "identity_snapshot" and isinstance(node.targets[0], (ast.Tuple, ast.List)):
                    target = node.targets[0]
                    for index, tgt in enumerate(target.elts):
                        if isinstance(tgt, ast.Name) and index in identity_direct_positions:
                            annotations[tgt.id] = DIRECT_BYTES
    return annotations


def _classify_expr(
    expr: ast.AST | None,
    local_assignments: dict[str, list[tuple[int, ast.AST]]],
    enclosing_fn: ast.FunctionDef | None,
    before_line: int,
    annotations: dict[str, str] | None = None,
    seen_names: set[tuple[str, int]] | None = None,
) -> str:
    annotations = annotations or {}
    seen_names = seen_names if seen_names is not None else set()
    if expr is None:
        return UNCLASSIFIED
    if isinstance(expr, ast.Name):
        key = (expr.id, before_line)
        if key in seen_names:
            return UNCLASSIFIED
        assignments = local_assignments.get(expr.id, [])
        prior = [pair for pair in assignments if pair[0] < before_line]
        if prior:
            seen_names.add(key)
            try:
                kinds = [
                    _classify_expr(
                        value,
                        local_assignments,
                        enclosing_fn,
                        assignment_line,
                        annotations,
                        seen_names,
                    )
                    for assignment_line, value in prior
                ]
            finally:
                seen_names.remove(key)
            # Snapshot variables initialized in a success path and reset to None
            # in an error path remain direct-byte typed (nullable bytes).
            if DIRECT_BYTES in kinds and all(
                kind in (DIRECT_BYTES, SCALAR, UNCLASSIFIED) for kind in kinds
            ):
                return DIRECT_BYTES
            if HEX_ENCODE in kinds and all(
                kind in (HEX_ENCODE, SCALAR, UNCLASSIFIED) for kind in kinds
            ):
                return HEX_ENCODE
            if JSON_TEXT in kinds and all(
                kind in (JSON_TEXT, SCALAR, UNCLASSIFIED) for kind in kinds
            ):
                return JSON_TEXT
            return kinds[-1]
        if enclosing_fn is not None and expr.id in annotations:
            return annotations[expr.id]
        return UNCLASSIFIED
    if isinstance(expr, ast.Call):
        name = _call_name(expr)
        if isinstance(expr.func, ast.Name):
            if name == "_hex":
                return HEX_ENCODE
            if name == "_snapshot_bytes":
                return DIRECT_BYTES
            if name == "_format_iface_for_emit":
                return TEXT
            if name in ("bool", "int", "float", "len", "min", "max"):
                return SCALAR
            if name == "bytes":
                return DIRECT_BYTES
        if isinstance(expr.func, ast.Attribute):
            if isinstance(expr.func.value, ast.Name) and expr.func.value.id == "json" and name == "dumps":
                return JSON_TEXT
            if name == "hex":
                return HEX_ENCODE
            if name == "to_bytes":
                return DIRECT_BYTES
            if name == "decode":
                return TEXT
        return UNCLASSIFIED
    if isinstance(expr, ast.Constant):
        if isinstance(expr.value, bytes):
            return DIRECT_BYTES
        if isinstance(expr.value, str):
            return TEXT
        if isinstance(expr.value, bool) or isinstance(expr.value, (int, float)) or expr.value is None:
            return SCALAR
        return UNCLASSIFIED
    if isinstance(expr, ast.IfExp):
        body_kind = _classify_expr(expr.body, local_assignments, enclosing_fn, before_line, annotations)
        else_kind = _classify_expr(expr.orelse, local_assignments, enclosing_fn, before_line, annotations)
        if body_kind == DIRECT_BYTES or else_kind == DIRECT_BYTES:
            if body_kind in (DIRECT_BYTES, SCALAR, UNCLASSIFIED) and else_kind in (
                DIRECT_BYTES,
                SCALAR,
                UNCLASSIFIED,
            ):
                return DIRECT_BYTES
        if body_kind == HEX_ENCODE or else_kind == HEX_ENCODE:
            return HEX_ENCODE
        if body_kind == JSON_TEXT or else_kind == JSON_TEXT:
            return JSON_TEXT
        if body_kind == TEXT and else_kind == TEXT:
            return TEXT
        if body_kind == SCALAR and else_kind == SCALAR:
            return SCALAR
        return UNCLASSIFIED
    if isinstance(expr, ast.BinOp) and isinstance(expr.op, (ast.Add, ast.Mod)):
        left = _classify_expr(expr.left, local_assignments, enclosing_fn, before_line, annotations)
        right = _classify_expr(expr.right, local_assignments, enclosing_fn, before_line, annotations)
        if left == HEX_ENCODE or right == HEX_ENCODE:
            return HEX_ENCODE
        if left == DIRECT_BYTES or right == DIRECT_BYTES:
            return DIRECT_BYTES
        return TEXT
    if isinstance(expr, ast.Subscript):
        return UNCLASSIFIED
    if isinstance(expr, ast.Compare):
        return SCALAR
    return UNCLASSIFIED


def _dict_fields(
    dict_expr: ast.Dict,
    local_assignments: dict[str, list[tuple[int, ast.AST]]],
    enclosing_fn: ast.FunctionDef | None,
    before_line: int,
    annotations: dict[str, str],
) -> dict[str, str]:
    fields: dict[str, str] = {}
    for key, value in zip(dict_expr.keys, dict_expr.values):
        field_name = _literal_string(key)
        if field_name is None:
            continue  # **values expansion handled from builder call kwargs
        fields[field_name] = _classify_expr(
            value,
            local_assignments,
            enclosing_fn,
            before_line,
            annotations,
        )
    return fields


def _attempt_payload_fields(tree: ast.AST) -> tuple[ast.FunctionDef | None, dict[str, str]]:
    """Base fields returned by `_attempt_payload` (hash + originating key)."""
    func = _function_defs(tree).get("_attempt_payload")
    if func is None:
        return None, {}
    parents = _parent_map(tree)
    local = _assignments(tree, parents, [func], 10**9)
    annotations = _snapshot_annotations(tree)
    for node in ast.walk(func):
        if isinstance(node, ast.Return) and isinstance(node.value, ast.Dict):
            return func, _dict_fields(node.value, local, func, 10**9, annotations)
    return func, {}


def _resolve_payload_fields(
    tree: ast.AST,
    parents: dict[ast.AST, ast.AST],
    payload_expr: ast.AST,
    func_chain: list[ast.FunctionDef],
    emit_line: int,
    annotations: dict[str, str],
    depth: int = 0,
) -> tuple[dict[str, str] | None, bool, str | None]:
    if depth > 8:
        return None, False, UNCLASSIFIED
    enclosing_fn = func_chain[0] if func_chain else None
    local = _assignments(tree, parents, func_chain, emit_line)

    if isinstance(payload_expr, ast.Dict):
        return _dict_fields(payload_expr, local, enclosing_fn, emit_line, annotations), False, None
    if isinstance(payload_expr, ast.Name):
        prior = [pair for pair in local.get(payload_expr.id, []) if pair[0] < emit_line]
        if prior:
            assigned = prior[-1][1]
            fields, raw, kind = _resolve_payload_fields(
                tree, parents, assigned, func_chain, emit_line, annotations, depth + 1
            )
            if fields is not None:
                return fields, raw, kind
        kind = _classify_expr(payload_expr, local, enclosing_fn, emit_line, annotations) or UNCLASSIFIED
        return None, True, kind
    if isinstance(payload_expr, ast.Call) and _call_name(payload_expr) == "_attempt_payload":
        builder, base_fields = _attempt_payload_fields(tree)
        merged = dict(base_fields)
        if builder is not None:
            for kw in payload_expr.keywords:
                if kw.arg is not None:
                    merged[kw.arg] = SCALAR
        if not merged:
            kind = _classify_expr(payload_expr, local, enclosing_fn, emit_line, annotations) or UNCLASSIFIED
            return None, True, kind
        return merged, False, None
    kind = _classify_expr(payload_expr, local, enclosing_fn, emit_line, annotations) or UNCLASSIFIED
    return None, True, kind


def _callback_bindings(
    tree: ast.AST,
    bindings: list[BindingRow],
) -> tuple[dict[tuple[str, int], str], dict[str, str], dict[str, str], list[GateFinding]]:
    funcs = _function_defs(tree)
    by_site: dict[str, dict[int, str]] = {}
    for binding in bindings:
        by_site.setdefault(binding.call_site, {})[binding.argument_index] = binding.callback
    findings: list[GateFinding] = []

    for call_site, fn_name in (
        ("register_callbacks", "register_callbacks"),
        ("attach_lxmessage_callbacks", "attach_lxmessage_callbacks"),
    ):
        fn = funcs.get(fn_name)
        site_bindings = by_site.get(call_site, {})
        if fn is None:
            if site_bindings:
                first_line = min(
                    binding.line for binding in bindings if binding.call_site == call_site
                )
                findings.append(
                    GateFinding(
                        "MissingPythonFunction",
                        "-",
                        call_site,
                        first_line,
                        f"Kotlin binds {call_site} callbacks but Python has no {fn_name}() function",
                    )
                )
            continue
        positional_params = [arg.arg for arg in fn.args.args]
        callback_indices = [
            index for index, name in enumerate(positional_params) if name.startswith("on_")
        ]
        for index in callback_indices:
            if index not in site_bindings:
                findings.append(
                    GateFinding(
                        "UnboundCallbackParameter",
                        "-",
                        positional_params[index],
                        fn.lineno,
                        f"Python {fn_name}() callback parameter #{index} '{positional_params[index]}' has no Kotlin binding row",
                    )
                )
        for index, callback in site_bindings.items():
            if index >= len(positional_params) or index not in callback_indices:
                findings.append(
                    GateFinding(
                        "MisalignedCallbackBinding",
                        callback,
                        call_site,
                        fn.lineno,
                        f"Kotlin binding index #{index} does not match an on_* callback parameter of {fn_name}()",
                    )
                )
            if index >= len(positional_params):
                continue
            param_name = positional_params[index]
            global_targets = _global_assignments_for_param(fn, param_name)
            if call_site == "register_callbacks":
                for target in global_targets:
                    by_site.setdefault(call_site, {})[index] = callback
            else:
                by_site.setdefault(call_site, {})[index] = callback
    # Normalize lookup maps after completeness checks.
    param_to_property: dict[tuple[str, str], str] = {}
    global_to_property: dict[str, str] = {}
    for call_site, fn_name in (
        ("register_callbacks", "register_callbacks"),
        ("attach_lxmessage_callbacks", "attach_lxmessage_callbacks"),
    ):
        fn = funcs.get(fn_name)
        if fn is None:
            continue
        params = [arg.arg for arg in fn.args.args]
        site_bindings = by_site.get(call_site, {})
        for index, callback in site_bindings.items():
            if index >= len(params):
                continue
            param_name = params[index]
            param_to_property[(call_site, param_name)] = callback
            if call_site == "register_callbacks":
                for target in _global_assignments_for_param(fn, param_name):
                    global_to_property[target] = callback
    return param_to_property, global_to_property, by_site, findings


def _global_assignments_for_param(fn: ast.FunctionDef, param_name: str) -> set[str]:
    targets: set[str] = set()
    for node in ast.walk(fn):
        if isinstance(node, ast.Assign) and isinstance(node.value, ast.Name):
            if node.value.id == param_name:
                for target in node.targets:
                    if isinstance(target, ast.Name):
                        targets.add(target.id)
    return targets


def _callback_returning_functions(
    tree: ast.AST,
    global_to_property: dict[str, str],
) -> dict[str, str]:
    """Map helper functions whose single return value is a bound callback.

    A dispatch helper may select the installed callback under a lock and
    return it; the emitter then invokes the local alias. Scan return statements
    for direct references to callback globals so the gate follows that shape
    without hard-coding helper names.
    """
    helpers: dict[str, str] = {}
    for fn_name, fn in _function_defs(tree).items():
        returned: set[str] = set()
        for node in ast.walk(fn):
            if isinstance(node, ast.Return) and isinstance(node.value, ast.Name):
                mapped = global_to_property.get(node.value.id)
                if mapped is not None:
                    returned.add(mapped)
        if len(returned) == 1:
            helpers[fn_name] = returned.pop()
    return helpers


def _resolve_local_callback_alias(
    name: str,
    local: dict[str, list[tuple[int, ast.AST]]],
    global_to_property: dict[str, str],
    helper_to_callback: dict[str, str],
    seen: set[str],
) -> str | None:
    if name in seen:
        return None
    seen.add(name)
    for _, value in reversed(local.get(name, [])):
        if isinstance(value, ast.Name):
            if value.id in global_to_property:
                return global_to_property[value.id]
            resolved = _resolve_local_callback_alias(
                value.id,
                local,
                global_to_property,
                helper_to_callback,
                seen,
            )
            if resolved is not None:
                return resolved
        elif isinstance(value, ast.Call):
            helper = _call_name(value)
            if helper in helper_to_callback:
                return helper_to_callback[helper]
    return None


def _resolve_emit_callback(
    emit: ast.Call,
    tree: ast.AST,
    parents: dict[ast.AST, ast.AST],
    param_to_property: dict[tuple[str, str], str],
    global_to_property: dict[str, str],
    helper_to_callback: dict[str, str],
) -> str | None:
    if not emit.args:
        return None
    cb = emit.args[0]
    if not isinstance(cb, ast.Name):
        return None
    name = cb.id
    scope_fns = _enclosing_functions(emit, parents)
    # Attach callback parameters are visible inside attach_lxmessage_callbacks
    # and its nested closures.
    if any(fn.name == "attach_lxmessage_callbacks" for fn in scope_fns):
        mapped = param_to_property.get(("attach_lxmessage_callbacks", name))
        if mapped is not None:
            return mapped
    if name in global_to_property:
        return global_to_property[name]
    local = _assignments(tree, parents, scope_fns, emit.lineno)
    return _resolve_local_callback_alias(
        name,
        local,
        global_to_property,
        helper_to_callback,
        set(),
    )


def _check_consumer_pair(
    callback: str,
    field_name: str,
    producer_kind: str | None,
    consumer_kind: str,
    line: int,
    handler: str,
) -> GateFinding | None:
    if consumer_kind == "HEX_DECODE":
        if producer_kind == HEX_ENCODE:
            return GateFinding(
                "HexEncodedDecodedCallbackPair",
                callback,
                field_name,
                line,
                f"{handler}: Python hex-encodes '{field_name}' and Kotlin decodes it through dictBytes (hex encode→decode pair)",
            )
        if producer_kind == DIRECT_BYTES:
            return GateFinding(
                "ByteReaderContractMismatch",
                callback,
                field_name,
                line,
                f"{handler}: Python sends direct bytes for '{field_name}' but Kotlin reads hex through dictBytes",
            )
        return None
    if consumer_kind == "DIRECT_BYTES":
        if producer_kind == DIRECT_BYTES:
            return None
        if producer_kind == HEX_ENCODE:
            return GateFinding(
                "HexEncodedDirectByteCallbackField",
                callback,
                field_name,
                line,
                f"{handler}: Python hex-encodes '{field_name}' but Kotlin expects direct bytes for the private callback field",
            )
        if producer_kind is None:
            return GateFinding(
                "MissingDirectByteProducer",
                callback,
                field_name,
                line,
                f"{handler}: Kotlin expects direct bytes for '{field_name}' but Python payload does not produce that field",
            )
        return GateFinding(
            "DirectByteProducerMismatch",
            callback,
            field_name,
            line,
            f"{handler}: Kotlin expects direct bytes for '{field_name}' but Python producer is {producer_kind}",
        )
    if consumer_kind in ("TEXT", "SCALAR"):
        if producer_kind == DIRECT_BYTES:
            return GateFinding(
                "DirectByteTextConsumerMismatch",
                callback,
                field_name,
                line,
                f"{handler}: Python sends direct bytes for '{field_name}' but Kotlin consumes it as {consumer_kind}",
            )
        return None
    return GateFinding(
        "UnknownConsumerKind",
        callback,
        field_name,
        line,
        f"{handler}: unknown Kotlin consumer kind {consumer_kind!r} for '{field_name}'",
    )


def analyze_module(
    source: str,
    consumers: Iterable[ConsumerRow],
    bindings: Iterable[BindingRow],
) -> GateResult:
    tree = ast.parse(source)
    parents = _parent_map(tree)
    consumers_list = list(consumers)
    bindings_list = list(bindings)
    param_to_property, global_to_property, by_site, findings = _callback_bindings(tree, bindings_list)

    consumers_by_callback: dict[str, dict[str, set[str]]] = {}
    for row in consumers_list:
        consumers_by_callback.setdefault(row.callback, {}).setdefault(row.field, set()).add(row.kind)

    # Completeness: bound callback properties must have Kotlin handler
    # consumers in the inventory (or be a known raw object crossing). Current
    # PythonEventBridge callbacks all have handler consumer rows.
    for binding in bindings_list:
        if binding.callback not in consumers_by_callback:
            findings.append(
                GateFinding(
                    "UnclassifiedCallbackContract",
                    binding.callback,
                    binding.call_site,
                    binding.line,
                    f"Kotlin binding '{binding.callback}' has no handler consumer inventory",
                )
            )

    annotations = _snapshot_annotations(tree)
    helper_to_callback = _callback_returning_functions(tree, global_to_property)
    emit_inventory: list[str] = []

    for emit in ast.walk(tree):
        if not isinstance(emit, ast.Call) or _call_name(emit) != "_emit":
            continue
        if len(emit.args) != 2:
            continue
        callback = _resolve_emit_callback(
            emit,
            tree,
            parents,
            param_to_property,
            global_to_property,
            helper_to_callback,
        )
        func_chain = _enclosing_functions(emit, parents)
        payload_expr = emit.args[1]
        fields, raw_payload, raw_kind = _resolve_payload_fields(
            tree, parents, payload_expr, func_chain, emit.lineno, annotations
        )

        if fields is not None:
            if callback is None:
                payload_label = (
                    payload_expr.id
                    if isinstance(payload_expr, ast.Name)
                    else (_call_name(payload_expr) if isinstance(payload_expr, ast.Call) else "<dict>")
                    or "<dict>"
                )
                findings.append(
                    GateFinding(
                        "UnboundCallbackDictPayload",
                        "<unresolved>",
                        payload_label,
                        emit.lineno,
                        "Python _emit() dict payload uses a callback with no Kotlin binding row",
                    )
                )
                emit_inventory.append(
                    f"_emit@line {emit.lineno}: callback=<unresolved>, fields={sorted(fields)}"
                )
                continue
            manifest_fields = consumers_by_callback.get(callback)
            emit_inventory.append(
                f"_emit@line {emit.lineno}: callback={callback}, producers={sorted(fields.items())}"
            )
            if manifest_fields is None:
                findings.append(
                    GateFinding(
                        "UnclassifiedCallbackPayload",
                        callback,
                        "<dict>",
                        emit.lineno,
                        f"Python _emit() dict payload for bound callback '{callback}' has no Kotlin consumer inventory",
                    )
                )
                continue
            for field_name, kinds in sorted(manifest_fields.items()):
                producer_kind = fields.get(field_name)
                for consumer_kind in sorted(kinds):
                    finding = _check_consumer_pair(
                        callback,
                        field_name,
                        producer_kind,
                        consumer_kind,
                        emit.lineno,
                        callback,
                    )
                    if finding is not None:
                        findings.append(finding)
        else:
            # Raw non-dict payload (Python bytes/object).
            if callback is None:
                emit_inventory.append(
                    f"_emit@line {emit.lineno}: callback=<raw>, payload_kind={raw_kind}, raw_direct"
                )
                if raw_kind == HEX_ENCODE:
                    findings.append(
                        GateFinding(
                            "HexEncodedRawCallbackPayload",
                            "<unresolved>",
                            "<raw>",
                            emit.lineno,
                            "Python _emit() sends hex text to a raw callback with no binding row",
                        )
                    )
            else:
                emit_inventory.append(
                    f"_emit@line {emit.lineno}: callback={callback}, payload_kind={raw_kind}, raw_direct"
                )
                if raw_kind == HEX_ENCODE:
                    findings.append(
                        GateFinding(
                            "HexEncodedRawCallbackPayload",
                            callback,
                            "<raw>",
                            emit.lineno,
                            f"Python _emit() sends hex text for bound raw callback '{callback}'",
                        )
                    )

    return GateResult(
        findings=findings,
        consumers=consumers_list,
        bindings=bindings_list,
        emit_inventory=emit_inventory,
    )


def check_bridge(root: pathlib.Path, manifest_path: pathlib.Path) -> GateResult:
    consumers, bindings = _parse_manifest_rows(manifest_path)
    event_bridge = root / "rns-backend-py/src/main/python/event_bridge.py"
    if not event_bridge.is_file():
        raise FileNotFoundError(f"event_bridge.py missing: {event_bridge}")
    return analyze_module(event_bridge.read_text(), consumers, bindings)


def main(argv: list[str]) -> int:
    root = pathlib.Path.cwd()
    manifest = pathlib.Path("detekt-rules/build/bridge-contract.tsv")
    index = 0
    while index < len(argv):
        arg = argv[index]
        if arg == "--root":
            index += 1
            if index >= len(argv):
                print("--root requires a path", file=sys.stderr)
                return 2
            root = pathlib.Path(argv[index])
        elif arg == "--manifest":
            index += 1
            if index >= len(argv):
                print("--manifest requires a path", file=sys.stderr)
                return 2
            manifest = pathlib.Path(argv[index])
        else:
            print(f"unknown argument: {arg}", file=sys.stderr)
            return 2
        index += 1

    try:
        result = check_bridge(root, manifest)
    except (FileNotFoundError, ValueError) as exc:
        print(f"bridgeHexCheck: {exc}", file=sys.stderr)
        return 1

    textual = sorted(
        {
            f"{row.callback}.{row.field}:{row.kind}@{row.file}:{row.line}"
            for row in result.consumers
            if row.kind in ("TEXT", "SCALAR")
        }
    )
    print(
        "bridgeHexCheck inventory: "
        f"{len(result.consumers)} consumer row(s), {len(result.bindings)} binding row(s), "
        f"{len(result.emit_inventory)} emit call(s)"
    )
    for line in result.emit_inventory:
        print(f"  {line}")
    print(f"text-consuming callback paths retained: {len(textual)}")
    for entry in textual:
        print(f"  {entry}")

    if result.findings:
        print(f"bridgeHexCheck: {len(result.findings)} violation(s); failing.", file=sys.stderr)
        for finding in result.findings:
            print(
                f"  {finding.code}\t{finding.callback}\t{finding.field}\tline {finding.line}\t{finding.message}",
                file=sys.stderr,
            )
        return 1
    print("bridgeHexCheck: 0 hex encode→decode callback violations.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
