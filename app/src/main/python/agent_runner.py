import contextlib
import io
import json
import os
import sys
import traceback


def execute_code(code: str, workspace_dir: str) -> str:
    os.makedirs(workspace_dir, exist_ok=True)
    previous_cwd = os.getcwd()
    stdout_buf = io.StringIO()
    stderr_buf = io.StringIO()
    ok = True
    result_repr = ""

    try:
        os.chdir(workspace_dir)
        namespace = {
            "__name__": "__main__",
            "WORKSPACE_DIR": workspace_dir,
        }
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
