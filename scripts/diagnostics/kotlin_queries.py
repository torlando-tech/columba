"""Literal Room SQL inventory extracted from Kotlin DAO declarations.

This is intentionally a conservative source scanner for the report-only
prototype. Runtime/parser gaps are recorded, never silently dropped.
"""

from __future__ import annotations

import re
from dataclasses import dataclass

QUERY_ANNOTATIONS = {"Query", "RawQuery"}
GENERATED_ANNOTATIONS = {"Insert", "Update", "Delete", "Upsert"}
SCANNED_ANNOTATIONS = QUERY_ANNOTATIONS | GENERATED_ANNOTATIONS
DECLARATION_MODIFIERS = {
    "public",
    "private",
    "protected",
    "internal",
    "suspend",
    "abstract",
    "override",
    "open",
    "final",
    "expect",
    "actual",
    "inline",
}
DEFAULT_PARAM = "0"


@dataclass(frozen=True)
class QueryDeclaration:
    dao: str
    method: str
    signature: str
    line: int
    sql: str
    fingerprint: str
    parameters: tuple[str, ...] = ()
    parameter_types: tuple[str, ...] = ()
    nullable_parameters: tuple[str, ...] = ()


@dataclass(frozen=True)
class GapDeclaration:
    dao: str
    method: str | None
    signature: str | None
    line: int
    kind: str
    reason: str


def normalize_whitespace(text: str) -> str:
    return re.sub(r"\s+", " ", text).strip()


def normalize_sql_whitespace(sql: str) -> str:
    """Collapse SQL whitespace outside quoted literals and identifiers."""
    out: list[str] = []
    i = 0
    n = len(sql)
    while i < n:
        char = sql[i]
        if char in ("'", '"', "`"):
            quote = char
            out.append(char)
            i += 1
            while i < n:
                inner = sql[i]
                out.append(inner)
                i += 1
                if inner == quote:
                    if quote in ("'", '"') and i < n and sql[i] == quote:
                        out.append(sql[i])
                        i += 1
                    else:
                        break
            continue
        if char.isspace():
            while i < n and sql[i].isspace():
                i += 1
            if out and out[-1] != " ":
                out.append(" ")
            continue
        out.append(char)
        i += 1
    return "".join(out).strip()


def query_fingerprint(sql: str) -> str:
    return normalize_sql_whitespace(sql)


def _skip_quoted(source: str, start: int) -> int:
    """Skip a Kotlin string/raw-string/char literal; return index after it."""
    if source.startswith('"""', start):
        end = source.find('"""', start + 3)
        return len(source) if end < 0 else end + 3
    quote = source[start]
    i = start + 1
    while i < len(source):
        char = source[i]
        if char == "\\":
            i += 2
            continue
        if char == quote:
            return i + 1
        i += 1
    return len(source)


def _decode_single_string(raw: str) -> str:
    escapes = {"n": "\n", "r": "\r", "t": "\t", '"': '"', "\\": "\\", "$": "$", "b": "\b"}
    out: list[str] = []
    i = 0
    while i < len(raw):
        if raw[i] == "\\" and i + 1 < len(raw):
            out.append(escapes.get(raw[i + 1], raw[i + 1]))
            i += 2
        else:
            out.append(raw[i])
            i += 1
    return "".join(out)


def _skip_space_comments(source: str, pos: int) -> int:
    n = len(source)
    while pos < n:
        if source[pos].isspace():
            pos += 1
        elif source.startswith("//", pos):
            end = source.find("\n", pos)
            pos = n if end < 0 else end + 1
        elif source.startswith("/*", pos):
            end = source.find("*/", pos + 2)
            pos = n if end < 0 else end + 2
        else:
            break
    return pos


def _skip_annotation(source: str, pos: int) -> int:
    """Skip @Name and any balanced argument parentheses."""
    match = re.match(r"@([A-Za-z_]\w*(?:\.[A-Za-z_]\w*)*)", source[pos:])
    if not match:
        return pos + 1
    i = pos + match.end()
    i = _skip_space_comments(source, i)
    if i < len(source) and source[i] == "(":
        i += 1
        depth = 1
        while i < len(source):
            char = source[i]
            if source.startswith('"""', i) or char in ('"', "'"):
                i = _skip_quoted(source, i)
                continue
            if source.startswith("//", i) or source.startswith("/*", i):
                i = _skip_space_comments(source, i)
                continue
            if char == "(":
                depth += 1
            elif char == ")":
                depth -= 1
                if depth == 0:
                    return i + 1
            i += 1
    return i


def _parse_query_literal(
    source: str, declaration_end: int
) -> tuple[str | None, int, str | None]:
    """Parse the literal argument of @Query; ``declaration_end`` is after @Name."""
    i = declaration_end
    i = _skip_space_comments(source, i)
    if i >= len(source) or source[i] != "(":
        return None, i, "@Query without an argument list"
    i += 1
    i = _skip_space_comments(source, i)
    named_arg = re.match(r"value\s*=", source[i:])
    if named_arg:
        i += named_arg.end()
        i = _skip_space_comments(source, i)
    if source.startswith('"""', i):
        end = source.find('"""', i + 3)
        if end < 0:
            return None, i, "unterminated triple-quoted @Query SQL"
        sql = source[i + 3 : end]
        close = end + 3
    elif i < len(source) and source[i] == '"':
        start = i + 1
        i = _skip_quoted(source, i)
        if i > len(source) or not source[start : i].endswith('"'):
            return None, i, "unterminated quoted @Query SQL"
        raw = source[start : i - 1]
        sql = _decode_single_string(raw)
        close = i
    else:
        return None, i, "@Query SQL is not a string literal (dynamic SQL unsupported)"
    i = _skip_space_comments(source, close)
    if i < len(source) and source[i] == ",":
        i += 1
        i = _skip_space_comments(source, i)
    if i >= len(source) or source[i] != ")":
        return None, close, "unexpected tokens after @Query literal"
    return sql, i + 1, None


def _find_top_level(text: str, needle: str) -> int:
    depth = 0
    i = 0
    while i < len(text):
        if text.startswith('"""', i) or text[i] in ('"', "'"):
            i = _skip_quoted(text, i)
            continue
        char = text[i]
        if char in "([<{":
            depth += 1
        elif char in ")]>}":
            depth -= 1
            if depth < 0:
                depth = 0
        elif char == needle and depth == 0:
            return i
        i += 1
    return -1


def _split_top_level(text: str, separator: str) -> list[str]:
    parts: list[str] = []
    start = 0
    depth = 0
    i = 0
    while i < len(text):
        if text.startswith('"""', i) or text[i] in ('"', "'"):
            i = _skip_quoted(text, i)
            continue
        char = text[i]
        if char in "([<{":
            depth += 1
        elif char in ")]>}":
            depth -= 1
            if depth < 0:
                depth = 0
        elif char == separator and depth == 0:
            parts.append(text[start:i])
            start = i + 1
        i += 1
    parts.append(text[start:])
    return parts


def _parameter_metadata(params: str) -> tuple[list[str], list[str], list[str]]:
    """Return parameter names, normalized types and nullable parameter names."""
    names: list[str] = []
    types: list[str] = []
    nullable_names: list[str] = []
    for part in _split_top_level(params, ","):
        part = part.strip()
        if not part:
            continue
        default = _find_top_level(part, "=")
        if default >= 0:
            part = part[:default]
        colon = _find_top_level(part, ":")
        name = ""
        if colon >= 0:
            before = part[:colon].strip()
            name_match = re.match(r"([A-Za-z_]\w*)", before)
            if name_match:
                name = name_match.group(1)
            part = part[colon + 1 :]
        nullable = "?" in part
        if name and nullable:
            nullable_names.append(name)
        if name:
            names.append(name)
        # Kotlin nullability is not an overload identity; Room cannot overload
        # DAO methods by nullable vs non-nullable parameter alone.
        types.append(normalize_whitespace(part.replace("?", "")))
    return names, types, nullable_names


def _parameter_types(params: str) -> list[str]:
    _, types, _ = _parameter_metadata(params)
    return types


def _parse_method_after(
    source: str, pos: int
) -> tuple[str, str, int, tuple[str, ...], tuple[str, ...], tuple[str, ...]] | None:
    """Find the next fun declaration; return name, signature, line and parameters."""
    i = pos
    n = len(source)
    while i < n:
        i = _skip_space_comments(source, i)
        if i >= n:
            return None
        if source[i] == "@":
            i = _skip_annotation(source, i)
            continue
        token_match = re.match(r"([A-Za-z_]\w*)\b", source[i:])
        if token_match:
            token = token_match.group(1)
            if token in DECLARATION_MODIFIERS:
                i += token_match.end()
                continue
            if token == "fun":
                i += token_match.end()
                i = _skip_space_comments(source, i)
                name_match = re.match(r"([A-Za-z_]\w*)", source[i:])
                if not name_match:
                    return None
                name = name_match.group(1)
                i += name_match.end()
                i = _skip_space_comments(source, i)
                if i >= n or source[i] != "(":
                    return None
                open_paren = i
                depth = 1
                line = source.count("\n", 0, open_paren) + 1
                i += 1
                while i < n:
                    if source.startswith('"""', i) or source[i] in ('"', "'"):
                        i = _skip_quoted(source, i)
                        continue
                    if source.startswith("//", i) or source.startswith("/*", i):
                        i = _skip_space_comments(source, i)
                        continue
                    if source[i] == "(":
                        depth += 1
                    elif source[i] == ")":
                        depth -= 1
                        if depth == 0:
                            params = source[open_paren + 1 : i]
                            names, types, nullable_names = _parameter_metadata(params)
                            signature = f"fun {name}(" + ", ".join(types) + ")"
                            return (
                                name,
                                signature,
                                line,
                                tuple(names),
                                tuple(types),
                                tuple(nullable_names),
                            )
                    i += 1
                return None
            # Some other declaration/property appeared before fun: stop rather than
            # attaching a distant method to this annotation.
            if token not in {"var", "val", "class", "interface", "object"}:
                return None
            return None
        # punctuation/brace: stop scanning this declaration region
        return None
    return None


def scan_declarations(source: str, dao: str) -> tuple[list[QueryDeclaration], list[GapDeclaration]]:
    """Inventory @Query declarations and explicitly record unsupported gaps."""
    queries: list[QueryDeclaration] = []
    gaps: list[GapDeclaration] = []
    i = 0
    n = len(source)
    while i < n:
        if source.startswith("//", i) or source.startswith("/*", i):
            i = _skip_space_comments(source, i)
            continue
        if source.startswith('"""', i) or source[i] in ('"', "'"):
            i = _skip_quoted(source, i)
            continue
        if source[i] != "@":
            i += 1
            continue
        annotation_start = i
        match = re.match(r"@([A-Za-z_]\w*(?:\.[A-Za-z_]\w*)*)", source[i:])
        if not match:
            i += 1
            continue
        full_name = match.group(1)
        name = full_name.rsplit(".", 1)[-1]
        annotation_line = source.count("\n", 0, annotation_start) + 1
        if name == "Query":
            sql, after, error = _parse_query_literal(source, annotation_start + match.end())
            if error is not None or sql is None:
                declaration = _parse_method_after(source, after)
                gaps.append(
                    GapDeclaration(
                        dao=dao,
                        method=declaration[0] if declaration else None,
                        signature=declaration[1] if declaration else None,
                        line=annotation_line,
                        kind="parse_failure",
                        reason=error or "unparseable @Query annotation",
                    )
                )
                i = after
                continue
            declaration = _parse_method_after(source, after)
            if declaration is None:
                gaps.append(
                    GapDeclaration(
                        dao=dao,
                        method=None,
                        signature=None,
                        line=annotation_line,
                        kind="parse_failure",
                        reason="@Query literal has no recognizable fun declaration",
                    )
                )
                i = after
                continue
            (
                method,
                signature,
                declaration_line,
                parameter_names,
                parameter_types,
                nullable_parameters,
            ) = declaration
            queries.append(
                QueryDeclaration(
                    dao=dao,
                    method=method,
                    signature=signature,
                    line=declaration_line,
                    sql=sql,
                    fingerprint=query_fingerprint(sql),
                    parameters=parameter_names,
                    parameter_types=parameter_types,
                    nullable_parameters=nullable_parameters,
                )
            )
            i = after
            continue
        if name in SCANNED_ANNOTATIONS:
            if name == "RawQuery":
                kind = "raw_query"
                reason = "@RawQuery has no literal SQL for static analysis"
            else:
                kind = "generated_operation"
                reason = f"@{name} generates Room SQL not declared as a literal @Query"
            after = _skip_annotation(source, annotation_start)
            declaration = _parse_method_after(source, after)
            gaps.append(
                GapDeclaration(
                    dao=dao,
                    method=declaration[0] if declaration else None,
                    signature=declaration[1] if declaration else None,
                    line=declaration[2] if declaration else annotation_line,
                    kind=kind,
                    reason=reason,
                )
            )
            i = after
            continue
        i += match.end()
    return queries, gaps
