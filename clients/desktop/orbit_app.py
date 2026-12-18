"""What the packaged app starts: the app, or with --engine the engine behind it."""

import os
import sys

# PyInstaller points this at its own libraries; the programs Orbit opens need the system's.
if "LD_LIBRARY_PATH_ORIG" in os.environ:
    os.environ["LD_LIBRARY_PATH"] = os.environ.pop("LD_LIBRARY_PATH_ORIG")
else:
    os.environ.pop("LD_LIBRARY_PATH", None)

if sys.argv[1:2] == ["--engine"]:
    from orbit.cli import main

    sys.exit(main(sys.argv[2:]))

from orbit.app import main  # noqa: E402

sys.exit(main())
