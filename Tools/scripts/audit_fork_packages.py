"""Offline architecture and fork-migration auditor for ChiyoGram.

Validates package boundaries, legacy dependency isolation, migration allowlists,
Java-only policy under io.github.chiyomeow.chiyogram, and feature cycle checks.
"""

from __future__ import annotations

import argparse
import json
import re
import tempfile
from collections import Counter, defaultdict
from pathlib import Path
from typing import Dict, Iterable, List, Optional, Sequence, Set, Tuple


REPO_ROOT = Path(__file__).resolve().parents[2]
DEFAULT_RULES_PATH = REPO_ROOT / "Tools" / "architecture" / "dependency-rules.json"
DEFAULT_ALLOWLIST_PATH = REPO_ROOT / "Tools" / "architecture" / "migration-allowlist.json"

TELEGRAM = "org.telegram"
_IDENT = r"[A-Za-z_]\w*"
_QUALIFIED_NAME = rf"{_IDENT}(?:\s*\.\s*{_IDENT})*"
_IMPORT_TARGET = rf"{_IDENT}(?:\s*\.\s*(?:{_IDENT}|\*))*"
PACKAGE_RE = re.compile(rf"^[ \t]*package\s+({_QUALIFIED_NAME})(?:[ \t]*;)?", re.MULTILINE)
IMPORT_RE = re.compile(
    rf"(?:^[ \t]*|(?<=;)[ \t]*)import\s+(?:(static)\s+)?({_IMPORT_TARGET})(?:[ \t]*;)?",
    re.MULTILINE,
)
JAVA_STRIP_RE = re.compile(
    r'//[^\n]*|/\*[\s\S]*?\*/|"""[\s\S]*?"""|"(?:\\.|[^"\\\n])*"|\'(?:\\.|[^\'\\\n])*\'',
    re.MULTILINE,
)


def collapse_qualified_name(raw: str) -> str:
    """Collapse whitespace/newlines around dots inside a parsed Java/Kotlin qualified name."""
    return re.sub(r"\s+", "", raw)


def _prefix_to_flexible_regex(prefix: str) -> str:
    """Build a regex matching a dotted package prefix even when split by whitespace/comments."""
    return r"\s*\.\s*".join(re.escape(part) for part in prefix.split("."))


def _blank_preserving_newlines(match: re.Match[str]) -> str:
    s = match.group(0)
    if "\n" not in s:
        return " " * len(s)
    return "\n" * s.count("\n")


def under(name: str, root: str) -> bool:
    return name == root or name.startswith(root + ".")


def matches_legacy_path(rel_path: str, legacy_pkgs: Sequence[str]) -> Optional[str]:
    """Return the matching legacy package if rel_path resides under java/<pkg>/ or kotlin/<pkg>/."""
    for lp in legacy_pkgs:
        lp_rel = lp.replace(".", "/")
        if rel_path.startswith(f"java/{lp_rel}/") or rel_path.startswith(f"kotlin/{lp_rel}/"):
            return lp
    return None


def strip_comments_and_strings(text: str, is_kotlin: bool = False) -> str:
    """Strip Java/Kotlin comments and string/char literals while preserving newlines."""
    if not is_kotlin:
        return JAVA_STRIP_RE.sub(_blank_preserving_newlines, text)
    out: List[str] = []
    i = 0
    n = len(text)
    block_depth = 0
    while i < n:
        ch = text[i]
        nxt = text[i + 1] if i + 1 < n else ""

        if block_depth > 0:
            if is_kotlin and ch == "/" and nxt == "*":
                block_depth += 1
                out.append("  ")
                i += 2
            elif ch == "*" and nxt == "/":
                block_depth -= 1
                out.append("  ")
                i += 2
            elif ch == "\n":
                out.append("\n")
                i += 1
            else:
                out.append(" ")
                i += 1
            continue

        # Line comment
        if ch == "/" and nxt == "/":
            out.append("  ")
            i += 2
            while i < n and text[i] != "\n":
                out.append(" ")
                i += 1
            continue

        # Block comment
        if ch == "/" and nxt == "*":
            block_depth = 1
            out.append("  ")
            i += 2
            continue

        # Kotlin raw triple-quoted string or Java text block """..."""
        if ch == '"' and text[i : i + 3] == '"""':
            out.append("   ")
            i += 3
            while i < n:
                if text[i : i + 3] == '"""':
                    out.append("   ")
                    i += 3
                    break
                out.append("\n" if text[i] == "\n" else " ")
                i += 1
            continue

        # Standard double-quoted string
        if ch == '"':
            out.append(" ")
            i += 1
            while i < n:
                c = text[i]
                if c == "\\" and i + 1 < n:
                    out.append("  ")
                    i += 2
                    continue
                if c == '"':
                    out.append(" ")
                    i += 1
                    break
                out.append("\n" if c == "\n" else " ")
                i += 1
            continue

        # Character literal
        if ch == "'":
            out.append(" ")
            i += 1
            while i < n:
                c = text[i]
                if c == "\\" and i + 1 < n:
                    out.append("  ")
                    i += 2
                    continue
                if c == "'":
                    out.append(" ")
                    i += 1
                    break
                out.append("\n" if c == "\n" else " ")
                i += 1
            continue

        out.append(ch)
        i += 1

    return "".join(out)


def normalize_imported_target(is_static: bool, target: str) -> str:
    """Normalize static imports to their enclosing class/symbol prefix."""
    if not is_static:
        return target
    parts = target.split(".")
    if len(parts) >= 2:
        return ".".join(parts[:-1])
    return target


def extract_fqn_references(code_without_comments_and_imports: str, prefixes: Sequence[str]) -> Set[str]:
    """Find fully-qualified references starting with any of the given package prefixes,
    including references split across lines or separated by whitespace/comments around dots.
    """
    if not prefixes:
        return set()
    escaped = "|".join(_prefix_to_flexible_regex(p) for p in prefixes)
    pattern = re.compile(rf"(?<![\w.])(?:{escaped})(?:\s*\.\s*[A-Za-z_]\w*)+")
    refs: Set[str] = set()
    for match in pattern.finditer(code_without_comments_and_imports):
        token = collapse_qualified_name(match.group(0))
        refs.add(normalize_fqn_class(token, prefixes))
    return refs


def normalize_fqn_class(token: str, prefixes: Sequence[str]) -> str:
    """Trim trailing static member/method accesses after the class name segment.

    Example:
      tw.nekomimi.nekogram.helpers.BotHelper.wakeBotAccountsForPush
        -> tw.nekomimi.nekogram.helpers.BotHelper
      xyz.nextalone.nagram.NaConfig.INSTANCE.getPushServiceType
        -> xyz.nextalone.nagram.NaConfig
    """
    matched_prefix = ""
    for p in prefixes:
        if under(token, p) and len(p) > len(matched_prefix):
            matched_prefix = p
    if not matched_prefix or token == matched_prefix:
        return token
    rest = token[len(matched_prefix) + 1 :].split(".")
    collected: List[str] = matched_prefix.split(".")
    seen_class = False
    for seg in rest:
        if not seen_class:
            collected.append(seg)
            if seg and seg[0].isupper():
                seen_class = True
        else:
            # Stop at member/method/INSTANCE/Companion access after the top-level class.
            break
    return ".".join(collected)


def strip_package_and_import_lines(code: str) -> str:
    stripped = PACKAGE_RE.sub(_blank_preserving_newlines, code)
    return IMPORT_RE.sub(_blank_preserving_newlines, stripped)


def parse_chiyo_layer_and_feature(pkg_or_fqn: str, root_pkg: str) -> Tuple[Optional[str], Optional[str]]:
    if not under(pkg_or_fqn, root_pkg) or pkg_or_fqn == root_pkg:
        return None, None
    rest = pkg_or_fqn[len(root_pkg) + 1 :].split(".")
    if not rest:
        return None, None
    layer = rest[0]
    if layer and layer[0].isupper():
        return None, None
    feature = None
    if layer == "features" and len(rest) >= 2 and rest[1] and not rest[1][0].isupper():
        feature = rest[1]
    return layer, feature


def find_cycles(graph: Dict[str, Set[str]]) -> List[List[str]]:
    """Return sorted deterministic list of directed cycles in graph."""
    WHITE, GRAY, BLACK = 0, 1, 2
    color: Dict[str, int] = defaultdict(int)
    stack: List[str] = []
    cycles: List[List[str]] = []
    seen_canonical: Set[Tuple[str, ...]] = set()

    nodes = sorted(set(graph.keys()) | {dst for dsts in graph.values() for dst in dsts})

    def dfs(u: str) -> None:
        color[u] = GRAY
        stack.append(u)
        for v in sorted(graph.get(u, ())):
            if color[v] == GRAY:
                idx = stack.index(v)
                cyc = stack[idx:] + [v]
                # Canonicalize rotation to avoid duplicates.
                core = cyc[:-1]
                min_i = min(range(len(core)), key=lambda k: core[k])
                canon = tuple(core[min_i:] + core[:min_i])
                if canon not in seen_canonical:
                    seen_canonical.add(canon)
                    cycles.append(list(canon) + [canon[0]])
            elif color[v] == WHITE:
                dfs(v)
        stack.pop()
        color[u] = BLACK

    for node in nodes:
        if color[node] == WHITE:
            dfs(node)
    return cycles


def load_rules(rules_path: Path) -> dict:
    data = json.loads(rules_path.read_text(encoding="utf-8"))
    required = ("schemaVersion", "currentPhase", "rootPackage", "legacyPackages", "topLevelLayers")
    for field in required:
        if field not in data:
            raise ValueError(f"Missing required field '{field}' in {rules_path}")
    return data


def load_allowlist(allowlist_path: Path) -> List[dict]:
    if not allowlist_path.is_file():
        return []
    raw = json.loads(allowlist_path.read_text(encoding="utf-8"))
    if isinstance(raw, list):
        return raw
    if isinstance(raw, dict) and isinstance(raw.get("entries"), list):
        return raw["entries"]
    raise ValueError(f"Invalid allowlist format in {allowlist_path}")


def is_specific_class_reference(dep: str, legacy_packages: Sequence[str]) -> bool:
    if not dep or "*" in dep:
        return False
    if not any(under(dep, lp) and dep != lp for lp in legacy_packages):
        return False
    last = dep.split(".")[-1]
    return bool(last) and last[0].isupper()


def resolve_allowlist_source(
    source: str,
    main_dir: Path,
    root_pkg: str,
    known_main_files: Dict[str, str],
) -> Tuple[Optional[str], Optional[str]]:
    """Resolve an allowlist 'source' (FQN class or main-relative path) to (rel_path, fqn_class)."""
    if not source or "*" in source:
        return None, None
    # Form 1: main-relative path like java/io/github/chiyomeow/chiyogram/.../Foo.java
    if source in known_main_files:
        return source, known_main_files[source]
    # Form 2: fully-qualified class name like io.github.chiyomeow.chiyogram.features.foo.Bar
    if under(source, root_pkg):
        rel_java = "java/" + source.replace(".", "/") + ".java"
        if rel_java in known_main_files:
            return rel_java, source
        rel_kt = "kotlin/" + source.replace(".", "/") + ".kt"
        if rel_kt in known_main_files:
            return rel_kt, source
    return None, None


def audit(
    module_dir: Path,
    rules: dict,
    allowlist_entries: List[dict],
    focus: Optional[str] = None,
    current_phase_override: Optional[int] = None,
    quiet: bool = False,
) -> List[str]:
    main_dir = module_dir / "src" / "main"
    test_dir = module_dir / "src" / "test"
    android_test_dir = module_dir / "src" / "androidTest"

    root_pkg: str = rules["rootPackage"]
    legacy_pkgs: Tuple[str, ...] = tuple(rules["legacyPackages"])
    no_exception_layers: Set[str] = set(rules.get("noLegacyExceptionLayers", ["core", "utils"]))
    top_level_layers: Dict[str, Set[str]] = {
        k: set(v) for k, v in rules["topLevelLayers"].items()
    }
    allowed_feature_deps: Dict[str, Set[str]] = {
        k: set(v) for k, v in rules.get("allowedFeatureDependencies", {}).items()
    }
    current_phase: int = (
        current_phase_override if current_phase_override is not None else int(rules["currentPhase"])
    )

    roots = (TELEGRAM, root_pkg, *legacy_pkgs)

    def owner_of(pkg: str) -> str:
        return next((r for r in roots if under(pkg, r)), "other")

    if not (main_dir / "java").is_dir():
        raise FileNotFoundError(main_dir / "java")

    violations: List[str] = []

    # Validate rule graph itself has no cycles.
    for cyc in find_cycles(top_level_layers):
        violations.append(f"[rules] Cycle in topLevelLayers: {' -> '.join(cyc)}")
    for cyc in find_cycles(allowed_feature_deps):
        violations.append(f"[rules] Cycle in allowedFeatureDependencies: {' -> '.join(cyc)}")

    # Inventory counters
    sizes: Counter[str] = Counter()
    lines: Counter[str] = Counter()
    edges: Counter[Tuple[str, str]] = Counter()
    hotspots: Counter[str] = Counter()
    dependencies: Counter[str] = Counter()
    focused_files: Dict[str, List[str]] = {}
    mentions: List[str] = []
    telegram_mentions = 0

    old_name_re = re.compile(
        r"(?<![\w.])(?:" + "|".join(_prefix_to_flexible_regex(lp) for lp in legacy_pkgs) + r")\s*\."
    )
    target_re = re.compile(r"(?<![\w.])" + _prefix_to_flexible_regex(focus) + r"(?!\w)") if focus else None

    # First pass over src/main to collect metadata and references.
    chiyo_root_rel = root_pkg.replace(".", "/")
    known_main_files: Dict[str, str] = {}  # rel_path -> fqn_class
    chiyo_main_records: List[dict] = []
    observed_feature_graph: Dict[str, Set[str]] = defaultdict(set)

    for source_root in ("java", "kotlin"):
        folder = main_dir / source_root
        if not folder.is_dir():
            continue
        for file in sorted(folder.rglob("*")):
            if file.suffix not in (".java", ".kt"):
                continue
            rel_path = file.relative_to(main_dir).as_posix()
            raw_text = file.read_text(encoding="utf-8-sig")
            is_kt = file.suffix == ".kt"
            clean_code = strip_comments_and_strings(raw_text, is_kotlin=is_kt)

            pkg_match = PACKAGE_RE.search(clean_code)
            pkg_name = collapse_qualified_name(pkg_match.group(1)) if pkg_match else ""
            fqn_class = f"{pkg_name}.{file.stem}" if pkg_name else file.stem
            known_main_files[rel_path] = fqn_class

            owner = owner_of(pkg_name)
            in_chiyo_path = f"/{chiyo_root_rel}/" in f"/{rel_path}" or rel_path.startswith(
                f"{source_root}/{chiyo_root_rel}/"
            )
            if owner == root_pkg or in_chiyo_path:
                owner = root_pkg

            legacy_path_hit = matches_legacy_path(rel_path, legacy_pkgs)
            is_legacy_file = owner in legacy_pkgs or legacy_path_hit is not None
            if current_phase >= 7 and is_legacy_file:
                violations.append(
                    f"[legacy-retired] Legacy source file forbidden in Phase 7+: src/main/{rel_path} "
                    f"(package={pkg_name or '<default>'})"
                )

            sizes[owner] += 1
            if owner in legacy_pkgs or owner == root_pkg:
                lines[owner] += len(raw_text.splitlines())

            raw_imports = IMPORT_RE.findall(clean_code)
            imports = {
                normalize_imported_target(bool(st), collapse_qualified_name(tgt))
                for st, tgt in raw_imports
            }
            body_code = strip_package_and_import_lines(clean_code)

            legacy_imports = {imp for imp in imports if owner_of(imp) in legacy_pkgs}
            legacy_fqns = extract_fqn_references(body_code, legacy_pkgs)

            for dest in {owner_of(item) for item in legacy_imports} - {owner}:
                edges[(owner, dest)] += 1

            if current_phase >= 7 and owner != root_pkg and not is_legacy_file:
                for dep in sorted(legacy_imports | legacy_fqns):
                    kind = "import" if dep in legacy_imports else "fqn"
                    violations.append(
                        f"[legacy-retired] Forbidden legacy {kind} in Phase 7+: src/main/{rel_path} -> {dep}"
                    )

            if owner == TELEGRAM:
                if old_name_re.search(clean_code):
                    telegram_mentions += 1
                if legacy_imports:
                    hotspots[rel_path] = len(legacy_imports)
                    dependencies.update(legacy_imports)

            if owner == root_pkg:
                # Java-only check in src/main
                if is_kt:
                    violations.append(
                        f"[java-only] New Kotlin file forbidden in ChiyoGram main source: src/main/{rel_path}"
                    )

                chiyo_imports = {imp for imp in imports if under(imp, root_pkg)}
                chiyo_fqns = extract_fqn_references(body_code, (root_pkg,))
                chiyo_main_records.append(
                    {
                        "rel_path": rel_path,
                        "fqn_class": fqn_class,
                        "pkg_name": pkg_name,
                        "legacy_imports": sorted(legacy_imports),
                        "legacy_fqns": sorted(legacy_fqns),
                        "chiyo_refs": sorted(chiyo_imports | chiyo_fqns),
                    }
                )

            if target_re:
                if focus and under(pkg_name, focus):
                    focused_files[rel_path] = sorted(
                        item for item in (legacy_imports | legacy_fqns) if not under(item, focus)
                    )
                elif target_re.search(clean_code):
                    mentions.append(rel_path)

    # Validate allowlist entries against known main files and rules.
    valid_allowlist_by_file: Dict[str, Set[str]] = defaultdict(set)
    seen_allowlist_pairs: Set[Tuple[str, str]] = set()
    used_allowlist_pairs: Set[Tuple[str, str]] = set()
    allowlist_display_source: Dict[Tuple[str, str], str] = {}

    for idx, entry in enumerate(allowlist_entries):
        if not isinstance(entry, dict):
            violations.append(f"[allowlist] Entry #{idx} must be a JSON object")
            continue
        source = entry.get("source")
        dep = entry.get("dependency")
        remove_in = entry.get("removeIn")
        reason = entry.get("reason")

        if not isinstance(source, str) or not source.strip():
            violations.append(f"[allowlist] Entry #{idx} missing non-empty 'source'")
            continue
        if "*" in source:
            violations.append(f"[allowlist] Entry #{idx} uses forbidden wildcard in 'source': {source}")
            continue
        if not isinstance(dep, str) or not dep.strip():
            violations.append(f"[allowlist] Entry #{idx} missing non-empty 'dependency'")
            continue
        if not is_specific_class_reference(dep, legacy_pkgs):
            violations.append(
                f"[allowlist] Entry #{idx} 'dependency' must be a specific legacy class without wildcards: {dep}"
            )
            continue
        if not isinstance(remove_in, int) or isinstance(remove_in, bool) or remove_in <= 0:
            violations.append(f"[allowlist] Entry #{idx} 'removeIn' must be a positive integer phase: {remove_in!r}")
            continue
        if not isinstance(reason, str) or not reason.strip():
            violations.append(f"[allowlist] Entry #{idx} missing non-empty 'reason'")
            continue

        resolved_path, resolved_fqn = resolve_allowlist_source(source, main_dir, root_pkg, known_main_files)
        if resolved_path is None or resolved_fqn is None:
            violations.append(
                f"[allowlist] Entry #{idx} source file does not exist under {root_pkg}: {source}"
            )
            continue

        src_layer, _ = parse_chiyo_layer_and_feature(resolved_fqn, root_pkg)
        if src_layer in no_exception_layers:
            violations.append(
                f"[allowlist] Entry #{idx} forbidden in layer '{src_layer}' (zero legacy exceptions): {source} -> {dep}"
            )
            continue

        pair = (resolved_path, dep)
        if pair in seen_allowlist_pairs:
            violations.append(f"[allowlist] Duplicate entry for {source} -> {dep}")
            continue
        seen_allowlist_pairs.add(pair)
        allowlist_display_source[pair] = source

        if current_phase >= 7:
            violations.append(
                f"[allowlist] Legacy allowlist entries are forbidden in Phase 7+: {source} -> {dep}"
            )
            continue

        if remove_in <= current_phase:
            violations.append(
                f"[allowlist] Expired entry (removeIn=Phase {remove_in}, currentPhase={current_phase}): {source} -> {dep}"
            )
            continue

        valid_allowlist_by_file[resolved_path].add(dep)

    # Second pass: check ChiyoGram main files for legacy deps, layer rules, and feature deps.
    for rec in chiyo_main_records:
        rel_path = rec["rel_path"]
        pkg_name = rec["pkg_name"]
        src_layer, src_feature = parse_chiyo_layer_and_feature(pkg_name, root_pkg)

        if src_layer is None or src_layer not in top_level_layers:
            violations.append(
                f"[layer] File src/main/{rel_path} declares package '{pkg_name}' outside known top-level layers {sorted(top_level_layers)}"
            )

        # Legacy imports & FQN references
        all_legacy = sorted(set(rec["legacy_imports"]) | set(rec["legacy_fqns"]))
        allowed_for_file = valid_allowlist_by_file.get(rel_path, set())
        for dep in all_legacy:
            if src_layer in no_exception_layers:
                violations.append(
                    f"[legacy-dep] Forbidden legacy dependency in '{src_layer}' layer: src/main/{rel_path} -> {dep}"
                )
            elif dep in allowed_for_file:
                used_allowlist_pairs.add((rel_path, dep))
            else:
                kind = "import" if dep in rec["legacy_imports"] else "fqn"
                violations.append(
                    f"[legacy-dep] Unregistered legacy {kind} in src/main/{rel_path} -> {dep}"
                )

        # Internal ChiyoGram dependency direction & feature collaboration rules
        if src_layer in top_level_layers:
            allowed_dst_layers = top_level_layers[src_layer]
            for ref in rec["chiyo_refs"]:
                dst_layer, dst_feature = parse_chiyo_layer_and_feature(ref, root_pkg)
                if dst_layer is None:
                    continue
                if dst_layer != src_layer:
                    if dst_layer not in allowed_dst_layers:
                        violations.append(
                            f"[layer-dep] Forbidden dependency {src_layer} -> {dst_layer}: src/main/{rel_path} -> {ref}"
                        )
                elif src_layer == "features" and src_feature and dst_feature and src_feature != dst_feature:
                    observed_feature_graph[src_feature].add(dst_feature)
                    if dst_feature not in allowed_feature_deps.get(src_feature, set()):
                        violations.append(
                            f"[feature-dep] Unregistered cross-feature dependency features.{src_feature} -> features.{dst_feature}: src/main/{rel_path} -> {ref}"
                        )

    # Check feature cycles across actual observed dependencies.
    for cyc in find_cycles(observed_feature_graph):
        violations.append(f"[feature-cycle] Cyclic dependency among features: {' -> '.join(cyc)}")

    # Check unused / stale allowlist entries.
    for pair in sorted(seen_allowlist_pairs):
        rel_path, dep = pair
        if dep in valid_allowlist_by_file.get(rel_path, set()) and pair not in used_allowlist_pairs:
            violations.append(
                f"[allowlist] Stale/unused allowlist entry (dependency no longer present): {allowlist_display_source[pair]} -> {dep}"
            )

    # Third pass: check src/test and src/androidTest for Java-only policy (always)
    # and zero compile-time legacy references (Phase 7+; historical strings/comments remain allowed).
    for scope_name, scope_dir in (("src/test", test_dir), ("src/androidTest", android_test_dir)):
        if not scope_dir.is_dir():
            continue
        for source_root in ("java", "kotlin"):
            folder = scope_dir / source_root
            if not folder.is_dir():
                continue
            for file in sorted(folder.rglob("*")):
                if file.suffix not in (".java", ".kt"):
                    continue
                is_kt = file.suffix == ".kt"
                rel_path = file.relative_to(scope_dir).as_posix()
                raw_text = file.read_text(encoding="utf-8-sig")
                clean_code = strip_comments_and_strings(raw_text, is_kotlin=is_kt)
                pkg_match = PACKAGE_RE.search(clean_code)
                pkg_name = collapse_qualified_name(pkg_match.group(1)) if pkg_match else ""
                in_chiyo_path = f"/{chiyo_root_rel}/" in f"/{rel_path}" or rel_path.startswith(
                    f"{source_root}/{chiyo_root_rel}/"
                )
                if is_kt and (under(pkg_name, root_pkg) or in_chiyo_path):
                    violations.append(
                        f"[java-only] New Kotlin test file forbidden in ChiyoGram {scope_name}: {scope_name}/{rel_path}"
                    )
                if current_phase >= 7:
                    legacy_path_hit = matches_legacy_path(rel_path, legacy_pkgs)
                    if owner_of(pkg_name) in legacy_pkgs or legacy_path_hit is not None:
                        violations.append(
                            f"[legacy-retired] Legacy test file forbidden in Phase 7+: {scope_name}/{rel_path} "
                            f"(package={pkg_name or '<default>'})"
                        )
                        continue
                    raw_imports = IMPORT_RE.findall(clean_code)
                    imports = {
                        normalize_imported_target(bool(st), collapse_qualified_name(tgt))
                        for st, tgt in raw_imports
                    }
                    body_code = strip_package_and_import_lines(clean_code)
                    legacy_imports = {imp for imp in imports if owner_of(imp) in legacy_pkgs}
                    legacy_fqns = extract_fqn_references(body_code, legacy_pkgs)
                    for dep in sorted(legacy_imports | legacy_fqns):
                        kind = "import" if dep in legacy_imports else "fqn"
                        violations.append(
                            f"[legacy-retired] Forbidden legacy {kind} in {scope_name} (Phase 7+): {scope_name}/{rel_path} -> {dep}"
                        )

    if not quiet:
        print("Source files by declared package (including subpackages)")
        for r in (*roots, "other"):
            print(f"{sizes[r]:5}  {r}")
        print("\nPhysical lines in extension packages (including comments and blank lines)")
        for r in (root_pkg, *legacy_pkgs):
            print(f"{lines[r]:6}  {r}")
        print("\nFiles with explicit cross-package imports (once per destination)")
        for (owner, dest), count in sorted(edges.items()):
            print(f"{count:5}  {owner} -> {dest}")
        print(f"\nTelegram files importing any fork: {len(hotspots)}")
        print(f"Telegram files mentioning any fork (excluding comments/strings): {telegram_mentions}")
        for counts, label in ((hotspots, "distinct imports per file"), (dependencies, "files per import")):
            print(f"Top 10 by {label}")
            for key, n in sorted(counts.items(), key=lambda item: (-item[1], item[0]))[:10]:
                print(f"{n:5}  {key}")

        print(f"\nArchitecture check (currentPhase={current_phase}): {len(violations)} violation(s)")
        for v in violations:
            print(f"  - {v}")

        if focus and target_re:
            print(f"\nFiles in {focus} and their fork references outside it: {len(focused_files)}")
            for path, external in focused_files.items():
                print(path)
                for item in external:
                    print(f"    -> {item}")
            print(f"\nSource files outside {focus} referencing it: {len(mentions)}")
            for path in mentions:
                print(path)
            for meta_file in (main_dir / "AndroidManifest.xml", module_dir / "proguard-rules.pro"):
                if not meta_file.is_file():
                    continue
                for number, line in enumerate(meta_file.read_text(encoding="utf-8-sig").splitlines(), 1):
                    if target_re.search(line):
                        print(f"{meta_file.relative_to(module_dir).as_posix()}:{number}")

    return violations


def _write_file(base: Path, rel: str, content: str) -> None:
    target = base / rel
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(content, encoding="utf-8")


def run_self_test() -> None:
    base_rules = load_rules(DEFAULT_RULES_PATH)

    def run_case(
        files: Dict[str, str],
        allowlist: Optional[List[dict]] = None,
        phase: int = 0,
    ) -> List[str]:
        with tempfile.TemporaryDirectory() as tmp:
            mod = Path(tmp) / "TMessagesProj"
            (mod / "src" / "main" / "java").mkdir(parents=True)
            for rel, content in files.items():
                _write_file(mod, rel, content)
            return audit(
                module_dir=mod,
                rules=base_rules,
                allowlist_entries=allowlist or [],
                current_phase_override=phase,
                quiet=True,
            )

    # 1. Clean Java module + pre-migration test importing legacy class + legacy name in comment/string -> PASS
    v = run_case(
        {
            "src/main/java/io/github/chiyomeow/chiyogram/updater/UpdatePolicy.java": """
                package io.github.chiyomeow.chiyogram.updater;
                // Legacy reference tw.nekomimi.nekogram.NekoConfig in comment should be ignored
                /* Block comment xyz.nextalone.nagram.NaConfig should be ignored */
                public final class UpdatePolicy {
                    String note = "com.radolyn.ayugram.AyuUtils.test()";
                }
            """,
            "src/test/java/io/github/chiyomeow/chiyogram/updater/UpdatePolicyTest.java": """
                package io.github.chiyomeow.chiyogram.updater;
                import tw.nekomimi.nekogram.updater.UpdateSecurityPolicy;
                public class UpdatePolicyTest {}
            """,
        }
    )
    assert not v, f"Case 1 failed: {v}"

    # 2. New Kotlin in src/main, src/test, src/androidTest -> FAIL
    v = run_case(
        {
            "src/main/java/io/github/chiyomeow/chiyogram/utils/Str.kt": "package io.github.chiyomeow.chiyogram.utils\nobject Str",
            "src/test/java/io/github/chiyomeow/chiyogram/utils/StrTest.kt": "package io.github.chiyomeow.chiyogram.utils\nclass StrTest",
            "src/androidTest/kotlin/io/github/chiyomeow/chiyogram/utils/StrAndroidTest.kt": "package io.github.chiyomeow.chiyogram.utils\nclass StrAndroidTest",
        }
    )
    assert len([x for x in v if x.startswith("[java-only]")]) == 3, f"Case 2 failed: {v}"

    # 3. Unregistered legacy import and inline FQN reference -> FAIL
    v = run_case(
        {
            "src/main/java/io/github/chiyomeow/chiyogram/features/bot/BotController.java": """
                package io.github.chiyomeow.chiyogram.features.bot;
                import tw.nekomimi.nekogram.NekoConfig;
                public class BotController {
                    void run() {
                        tw.nekomimi.nekogram.helpers.BotHelper.wakeBotAccountsForPush();
                    }
                }
            """
        }
    )
    assert any("NekoConfig" in x for x in v) and any("BotHelper" in x for x in v), f"Case 3 failed: {v}"

    # 4. Valid allowlist entry in features/ passes when removeIn > currentPhase, fails when expired
    adapter_files = {
        "src/main/java/io/github/chiyomeow/chiyogram/features/translator/LegacyAdapter.java": """
            package io.github.chiyomeow.chiyogram.features.translator;
            import tw.nekomimi.nekogram.translate.Translator;
            public class LegacyAdapter {}
        """
    }
    valid_al = [
        {
            "source": "io.github.chiyomeow.chiyogram.features.translator.LegacyAdapter",
            "dependency": "tw.nekomimi.nekogram.translate.Translator",
            "removeIn": 3,
            "reason": "Temporary bridge until Phase 3",
        }
    ]
    assert not run_case(adapter_files, valid_al, phase=2), "Case 4a should pass before removeIn phase"
    v_exp = run_case(adapter_files, valid_al, phase=3)
    assert any("Expired entry" in x for x in v_exp), f"Case 4b should fail at removeIn phase: {v_exp}"

    # 5. Allowlist forbidden in core/ and utils/
    v_core = run_case(
        {
            "src/main/java/io/github/chiyomeow/chiyogram/core/config/Store.java": """
                package io.github.chiyomeow.chiyogram.core.config;
                import tw.nekomimi.nekogram.NekoConfig;
                public class Store {}
            """
        },
        [
            {
                "source": "io.github.chiyomeow.chiyogram.core.config.Store",
                "dependency": "tw.nekomimi.nekogram.NekoConfig",
                "removeIn": 6,
                "reason": "Should be rejected in core",
            }
        ],
    )
    assert any("zero legacy exceptions" in x for x in v_core), f"Case 5 failed: {v_core}"

    # 6. Malformed / stale / duplicate / wildcard allowlist entries -> FAIL
    v_bad_al = run_case(
        {
            "src/main/java/io/github/chiyomeow/chiyogram/features/bot/Clean.java": """
                package io.github.chiyomeow.chiyogram.features.bot;
                public class Clean {}
            """
        },
        [
            {"source": "io.github.chiyomeow.chiyogram.features.bot.Missing", "dependency": "tw.nekomimi.nekogram.NekoConfig", "removeIn": 4, "reason": "missing"},
            {"source": "io.github.chiyomeow.chiyogram.features.bot.Clean", "dependency": "tw.nekomimi.nekogram.*", "removeIn": 4, "reason": "wildcard"},
            {"source": "io.github.chiyomeow.chiyogram.features.bot.Clean", "dependency": "tw.nekomimi.nekogram.translate", "removeIn": 4, "reason": "pkg-only"},
            {"source": "io.github.chiyomeow.chiyogram.features.bot.Clean", "dependency": "tw.nekomimi.nekogram.NekoConfig", "removeIn": 4, "reason": ""},
            {"source": "io.github.chiyomeow.chiyogram.features.bot.Clean", "dependency": "tw.nekomimi.nekogram.NekoConfig", "removeIn": 4, "reason": "unused"},
            {"source": "io.github.chiyomeow.chiyogram.features.bot.Clean", "dependency": "tw.nekomimi.nekogram.NekoConfig", "removeIn": 4, "reason": "duplicate"},
        ],
    )
    assert any("does not exist" in x for x in v_bad_al), f"Missing source check failed: {v_bad_al}"
    assert any("without wildcards" in x for x in v_bad_al), f"Wildcard check failed: {v_bad_al}"
    assert any("missing non-empty 'reason'" in x for x in v_bad_al), f"Reason check failed: {v_bad_al}"
    assert any("Duplicate entry" in x for x in v_bad_al), f"Duplicate check failed: {v_bad_al}"
    assert any("Stale/unused" in x for x in v_bad_al), f"Unused check failed: {v_bad_al}"

    # 7. Layer direction: allowed edges pass, reverse edges fail
    v_layer_ok = run_case(
        {
            "src/main/java/io/github/chiyomeow/chiyogram/settings/screens/AboutScreen.java": """
                package io.github.chiyomeow.chiyogram.settings.screens;
                import io.github.chiyomeow.chiyogram.updater.UpdateConfig;
                import io.github.chiyomeow.chiyogram.features.bot.BotController;
                public class AboutScreen {}
            """,
            "src/main/java/io/github/chiyomeow/chiyogram/features/translator/Engine.java": """
                package io.github.chiyomeow.chiyogram.features.translator;
                import io.github.chiyomeow.chiyogram.features.llm.LlmClient;
                public class Engine {}
            """,
        }
    )
    assert not v_layer_ok, f"Case 7a failed: {v_layer_ok}"

    v_layer_bad = run_case(
        {
            "src/main/java/io/github/chiyomeow/chiyogram/core/config/BadCore.java": """
                package io.github.chiyomeow.chiyogram.core.config;
                import io.github.chiyomeow.chiyogram.features.bot.BotController;
                public class BadCore {}
            """,
            "src/main/java/io/github/chiyomeow/chiyogram/features/llm/BadLlm.java": """
                package io.github.chiyomeow.chiyogram.features.llm;
                import io.github.chiyomeow.chiyogram.features.translator.Engine;
                public class BadLlm {}
            """,
            "src/main/java/io/github/chiyomeow/chiyogram/features/translator/BadTrans.java": """
                package io.github.chiyomeow.chiyogram.features.translator;
                import io.github.chiyomeow.chiyogram.features.llm.BadLlm;
                public class BadTrans {}
            """,
        }
    )
    assert any("core -> features" in x for x in v_layer_bad), f"Layer reverse check failed: {v_layer_bad}"
    assert any("features.llm -> features.translator" in x for x in v_layer_bad), f"Feature dep check failed: {v_layer_bad}"
    assert any("[feature-cycle]" in x for x in v_layer_bad), f"Feature cycle check failed: {v_layer_bad}"

    # 8. Phase 7 clean module with legitimate historical string/comment mentions (schema paths & negative manifest assertions) -> PASS
    v_p7_ok = run_case(
        {
            "src/main/java/io/github/chiyomeow/chiyogram/core/database/SchemaDoc.java": """
                package io.github.chiyomeow.chiyogram.core.database;
                // Migrated from com.radolyn.ayugram.database.AyuDatabase
                public final class SchemaDoc {
                    public static final String ASSET = "com.radolyn.ayugram.database.AyuDatabase/27.json";
                }
            """,
            "src/main/java/org/telegram/ui/CleanActivity.java": """
                package org.telegram.ui;
                import io.github.chiyomeow.chiyogram.core.database.SchemaDoc;
                public class CleanActivity {
                    String note = "tw.nekomimi.nekogram.NekoConfig";
                }
            """,
            "src/test/java/io/github/chiyomeow/chiyogram/ManifestGuardTest.java": """
                package io.github.chiyomeow.chiyogram;
                public class ManifestGuardTest {
                    boolean ok(String manifest) {
                        return !manifest.contains("tw.nekomimi.nekogram.")
                                && !manifest.contains("xyz.nextalone.nagram.");
                    }
                }
            """,
            "src/androidTest/java/io/github/chiyomeow/chiyogram/AyuSchemaTest.java": """
                package io.github.chiyomeow.chiyogram;
                public class AyuSchemaTest {
                    String asset = "com.radolyn.ayugram.database.AyuDatabase/27.json";
                }
            """,
        },
        phase=7,
    )
    assert not v_p7_ok, f"Case 8 (Phase 7 legitimate strings/comments) failed: {v_p7_ok}"

    # 9. Phase 7 re-adding legacy source files (matching package AND mismatched package in legacy dir) -> FAIL
    v_p7_files = run_case(
        {
            "src/main/java/tw/nekomimi/nekogram/NekoConfig.java": """
                package tw.nekomimi.nekogram;
                public class NekoConfig {}
            """,
            "src/main/kotlin/xyz/nextalone/nagram/Sneaky.kt": """
                package org.telegram.ui
                object Sneaky
            """,
        },
        phase=7,
    )
    assert len([x for x in v_p7_files if x.startswith("[legacy-retired]")]) == 2, (
        f"Case 9 (Phase 7 re-added legacy files) failed: {v_p7_files}"
    )

    # 10. Phase 7 FQN-only bypass without import in org.telegram (FilterTabsView class) & other import -> FAIL
    v_p7_fqn = run_case(
        {
            "src/main/java/org/telegram/ui/Components/FilterTabsView.java": """
                package org.telegram.ui.Components;
                public class FilterTabsView {
                    boolean bad() {
                        return xyz.nextalone.nagram.NaConfig.INSTANCE.getFolderTabIndicatorStroke().Bool();
                    }
                }
            """,
            "src/main/java/androidx/recyclerview/widget/Embedded.java": """
                package androidx.recyclerview.widget;
                import tw.nekomimi.nekogram.NekoConfig;
                public class Embedded {}
            """,
        },
        phase=7,
    )
    assert any("FilterTabsView.java" in x and "fqn" in x and "NaConfig" in x for x in v_p7_fqn), (
        f"Case 10a (Phase 7 FQN-only bypass) failed: {v_p7_fqn}"
    )
    assert any("Embedded.java" in x and "import" in x and "NekoConfig" in x for x in v_p7_fqn), (
        f"Case 10b (Phase 7 other import) failed: {v_p7_fqn}"
    )

    # 11. Phase 7 compile-time legacy imports/FQNs in src/test and src/androidTest + non-empty allowlist -> FAIL
    v_p7_tests = run_case(
        {
            "src/main/java/io/github/chiyomeow/chiyogram/features/bot/CleanBot.java": """
                package io.github.chiyomeow.chiyogram.features.bot;
                public class CleanBot {}
            """,
            "src/test/java/io/github/chiyomeow/chiyogram/BadUnitTest.java": """
                package io.github.chiyomeow.chiyogram;
                import tw.nekomimi.nekogram.config.LegacyConfigItemAdapter;
                public class BadUnitTest {}
            """,
            "src/androidTest/java/io/github/chiyomeow/chiyogram/BadInstrumentedTest.java": """
                package io.github.chiyomeow.chiyogram;
                public class BadInstrumentedTest {
                    Object o = com.radolyn.ayugram.database.AyuDatabase.class;
                }
            """,
        },
        allowlist=[
            {
                "source": "io.github.chiyomeow.chiyogram.features.bot.CleanBot",
                "dependency": "tw.nekomimi.nekogram.NekoConfig",
                "removeIn": 99,
                "reason": "Must be rejected in Phase 7 regardless of removeIn",
            }
        ],
        phase=7,
    )
    assert any("src/test/java/io/github/chiyomeow/chiyogram/BadUnitTest.java" in x for x in v_p7_tests), (
        f"Case 11a (Phase 7 unit test import) failed: {v_p7_tests}"
    )
    assert any("src/androidTest/java/io/github/chiyomeow/chiyogram/BadInstrumentedTest.java" in x and "fqn" in x for x in v_p7_tests), (
        f"Case 11b (Phase 7 androidTest FQN) failed: {v_p7_tests}"
    )
    assert any("forbidden in Phase 7+" in x for x in v_p7_tests), (
        f"Case 11c (Phase 7 allowlist rejection) failed: {v_p7_tests}"
    )

    # 12. Phase 7 multiline legacy package declaration in non-legacy directory & multiline import -> FAIL
    v_p7_multiline_pkg = run_case(
        {
            "src/main/java/org/telegram/DemoPkg.java": """
                package tw.nekomimi.
                    nekogram;
                public class DemoPkg {}
            """,
            "src/main/java/org/telegram/DemoImp.java": """
                package org.telegram;
                import xyz.nextalone.
                    /* comment */ nagram.NaConfig;
                public class DemoImp {}
            """,
        },
        phase=7,
    )
    assert any("DemoPkg.java" in x and "package=tw.nekomimi.nekogram" in x for x in v_p7_multiline_pkg), (
        f"Case 12a (Phase 7 multiline legacy package) failed: {v_p7_multiline_pkg}"
    )
    assert any("DemoImp.java" in x and "import" in x and "NaConfig" in x for x in v_p7_multiline_pkg), (
        f"Case 12b (Phase 7 multiline legacy import) failed: {v_p7_multiline_pkg}"
    )

    # 13. Phase 7 multiline FQN in src/test -> FAIL
    v_p7_test_multiline = run_case(
        {
            "src/test/java/org/telegram/MultilineFqnTest.java": """
                package org.telegram;
                public class MultilineFqnTest {
                    tw.nekomimi.nekogram.
                        NekoConfig c;
                }
            """
        },
        phase=7,
    )
    assert any("MultilineFqnTest.java" in x and "fqn" in x and "NekoConfig" in x for x in v_p7_test_multiline), (
        f"Case 13 (Phase 7 test multiline FQN) failed: {v_p7_test_multiline}"
    )

    # 14. Phase 7 comment-separated FQN in src/androidTest -> FAIL (while historical string in same module passes)
    v_p7_android_comment_fqn = run_case(
        {
            "src/androidTest/java/org/telegram/CommentFqnAndroidTest.java": """
                package org.telegram;
                public class CommentFqnAndroidTest {
                    tw.nekomimi.nekogram /* legacy */ .NekoConfig c;
                }
            """,
            "src/androidTest/java/io/github/chiyomeow/chiyogram/AllowedSchemaStringTest.java": """
                package io.github.chiyomeow.chiyogram;
                public class AllowedSchemaStringTest {
                    String asset = "com.radolyn.ayugram.database.AyuDatabase/27.json";
                }
            """,
        },
        phase=7,
    )
    assert any("CommentFqnAndroidTest.java" in x and "fqn" in x and "NekoConfig" in x for x in v_p7_android_comment_fqn), (
        f"Case 14a (Phase 7 androidTest comment-split FQN) failed: {v_p7_android_comment_fqn}"
    )
    assert not any("AllowedSchemaStringTest.java" in x for x in v_p7_android_comment_fqn), (
        f"Case 14b (Phase 7 allowed Room schema string) failed: {v_p7_android_comment_fqn}"
    )

    print("audit_fork_packages.py self-test passed (14 scenarios verified).")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--focus", help="List files, outgoing fork references, and external mentions of a package")
    parser.add_argument("--check", action="store_true", help="Exit non-zero if any architecture violation is found")
    parser.add_argument("--self-test", action="store_true", help="Run built-in self-tests for all architecture rules")
    parser.add_argument("--rules", type=Path, default=DEFAULT_RULES_PATH, help="Path to dependency-rules.json")
    parser.add_argument("--allowlist", type=Path, default=DEFAULT_ALLOWLIST_PATH, help="Path to migration-allowlist.json")
    parser.add_argument("--current-phase", type=int, default=None, help="Override currentPhase from dependency-rules.json")
    args = parser.parse_args()

    if args.self_test:
        run_self_test()
        return 0

    rules = load_rules(args.rules)
    allowlist_entries = load_allowlist(args.allowlist)
    violations = audit(
        module_dir=REPO_ROOT / "TMessagesProj",
        rules=rules,
        allowlist_entries=allowlist_entries,
        focus=args.focus,
        current_phase_override=args.current_phase,
    )
    if args.check and violations:
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
