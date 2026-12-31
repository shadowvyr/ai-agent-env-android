import contextlib
import importlib
import io
import json
import os
import sys
import traceback
import unittest


def _prepare_workspace_sys_path(workspace_dir: str) -> None:
    os.makedirs(workspace_dir, exist_ok=True)
    if workspace_dir not in sys.path:
        sys.path.insert(0, workspace_dir)
    # Invalidate cached workspace modules so edits to .py files take effect immediately
    importlib.invalidate_caches()
    to_unload = []
    norm_root = os.path.realpath(workspace_dir)
    for mod_name, mod in list(sys.modules.items()):
        mod_file = getattr(mod, "__file__", None)
        if mod_file:
            try:
                if os.path.realpath(mod_file).startswith(norm_root):
                    to_unload.append(mod_name)
            except Exception:
                pass
    for mod_name in to_unload:
        sys.modules.pop(mod_name, None)


def _build_workspace_helpers(workspace_dir: str) -> dict:
    norm_root = os.path.realpath(workspace_dir)

    def safe_path(rel_path: str = "") -> str:
        cleaned = (rel_path or "").strip().lstrip("/")
        target = os.path.realpath(os.path.join(norm_root, cleaned)) if cleaned else norm_root
        if target != norm_root and not target.startswith(norm_root + os.sep):
            raise PermissionError(f"تم حظر المسار خارج مساحة العمل المعزولة: {rel_path}")
        return target

    def list_files(path: str = "") -> list:
        base = safe_path(path)
        if not os.path.isdir(base):
            return []
        entries = []
        for root, dirs, files in os.walk(base):
            dirs[:] = sorted(d for d in dirs if d != "__pycache__" and not d.startswith("."))
            for d in dirs:
                rel = os.path.relpath(os.path.join(root, d), norm_root)
                entries.append(rel + "/")
            for f in sorted(files):
                if f.endswith(".pyc"):
                    continue
                rel = os.path.relpath(os.path.join(root, f), norm_root)
                entries.append(rel)
        return entries

    def read_file(path: str, max_chars: int = 32000) -> str:
        target = safe_path(path)
        if not os.path.isfile(target):
            raise FileNotFoundError(f"الملف غير موجود: {path}")
        with open(target, "r", encoding="utf-8") as fh:
            data = fh.read()
        if len(data) > max_chars:
            return data[:max_chars] + f"\n\n... [تم اقتطاع النص بعد {max_chars} حرف]"
        return data

    def write_file(path: str, content: str, append: bool = False) -> str:
        target = safe_path(path)
        parent = os.path.dirname(target)
        if parent:
            os.makedirs(parent, exist_ok=True)
        mode = "a" if append else "w"
        with open(target, mode, encoding="utf-8") as fh:
            fh.write(content)
        size = os.path.getsize(target)
        return f"تم حفظ {os.path.relpath(target, norm_root)} ({size} B)"

    def search_files(query: str, path: str = "", max_hits: int = 60) -> list:
        q = (query or "").strip().lower()
        if not q:
            return []
        base = safe_path(path)
        hits = []
        if os.path.isfile(base):
            candidates = [base]
        else:
            candidates = []
            for root, dirs, files in os.walk(base):
                dirs[:] = sorted(d for d in dirs if d != "__pycache__" and not d.startswith("."))
                for f in sorted(files):
                    full = os.path.join(root, f)
                    try:
                        if os.path.getsize(full) <= 1_024_000:
                            candidates.append(full)
                    except OSError:
                        pass
        for full in candidates:
            if len(hits) >= max_hits:
                break
            rel = os.path.relpath(full, norm_root)
            try:
                with open(full, "r", encoding="utf-8", errors="ignore") as fh:
                    for idx, line in enumerate(fh, start=1):
                        if len(hits) >= max_hits:
                            break
                        if q in line.lower():
                            hits.append(f"{rel}:{idx}: {line.strip()[:220]}")
            except OSError:
                pass
        return hits

    def run_unit_tests(pattern: str = "test*.py", path: str = "") -> dict:
        raw = run_tests(norm_root, pattern or "test*.py", path or "")
        return json.loads(raw)

    return {
        "WORKSPACE_DIR": norm_root,
        "safe_path": safe_path,
        "list_files": list_files,
        "read_file": read_file,
        "write_file": write_file,
        "search_files": search_files,
        "run_unit_tests": run_unit_tests,
    }


def execute_code(code: str, workspace_dir: str) -> str:
    _prepare_workspace_sys_path(workspace_dir)
    previous_cwd = os.getcwd()
    stdout_buf = io.StringIO()
    stderr_buf = io.StringIO()
    ok = True
    result_repr = ""

    try:
        os.chdir(workspace_dir)
        namespace = {"__name__": "__main__"}
        namespace.update(_build_workspace_helpers(workspace_dir))
        with contextlib.redirect_stdout(stdout_buf), contextlib.redirect_stderr(stderr_buf):
            compiled = compile(code, "<agent_python>", "exec")
            exec(compiled, namespace, namespace)
            if "_" in namespace:
                result_repr = repr(namespace["_"])
    except Exception:
        ok = False
        traceback.print_exc(file=stderr_buf)
    finally:
        try:
            os.chdir(previous_cwd)
        except Exception:
            pass

    return json.dumps(
        {
            "ok": ok,
            "python_version": sys.version.split()[0],
            "stdout": stdout_buf.getvalue(),
            "stderr": stderr_buf.getvalue(),
            "result": result_repr,
        },
        ensure_ascii=False,
    )


def run_tests(workspace_dir: str, test_pattern: str = "test*.py", target_path: str = "") -> str:
    _prepare_workspace_sys_path(workspace_dir)
    previous_cwd = os.getcwd()
    stream_buf = io.StringIO()
    stdout_buf = io.StringIO()
    stderr_buf = io.StringIO()
    tests_run = 0
    failures = 0
    errors = 0
    skipped = 0
    ok = False

    try:
        os.chdir(workspace_dir)
        loader = unittest.TestLoader()
        if target_path and target_path.strip():
            rel = target_path.strip().lstrip("/")
            full_target = os.path.realpath(os.path.join(workspace_dir, rel))
            if not full_target.startswith(os.path.realpath(workspace_dir)):
                raise PermissionError(f"Blocked test path outside workspace: {target_path}")
            if os.path.isdir(full_target):
                suite = loader.discover(start_dir=full_target, pattern=test_pattern or "test*.py", top_level_dir=workspace_dir)
            elif os.path.isfile(full_target):
                parent_dir = os.path.dirname(full_target)
                file_name = os.path.basename(full_target)
                suite = loader.discover(start_dir=parent_dir, pattern=file_name, top_level_dir=workspace_dir)
            else:
                raise FileNotFoundError(f"Test target not found: {target_path}")
        else:
            suite = loader.discover(start_dir=workspace_dir, pattern=test_pattern or "test*.py", top_level_dir=workspace_dir)

        runner = unittest.TextTestRunner(stream=stream_buf, verbosity=2)
        with contextlib.redirect_stdout(stdout_buf), contextlib.redirect_stderr(stderr_buf):
            result = runner.run(suite)

        tests_run = result.testsRun
        failures = len(result.failures)
        errors = len(result.errors)
        skipped = len(result.skipped)
        ok = result.wasSuccessful() and tests_run > 0
    except Exception:
        ok = False
        traceback.print_exc(file=stderr_buf)
    finally:
        try:
            os.chdir(previous_cwd)
        except Exception:
            pass

    combined_output = "\n".join(
        part.strip()
        for part in [stream_buf.getvalue(), stdout_buf.getvalue(), stderr_buf.getvalue()]
        if part and part.strip()
    )

    return json.dumps(
        {
            "ok": ok,
            "python_version": sys.version.split()[0],
            "tests_run": tests_run,
            "failures": failures,
            "errors": errors,
            "skipped": skipped,
            "output": combined_output,
        },
        ensure_ascii=False,
    )
