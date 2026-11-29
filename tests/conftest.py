"""Keep every test run away from real user data.

app.server resolves DATA_DIR once, at import time, and any test module may import it first
(directly or through desktop_app), so the temp folder is set here, before collection.
"""
import os
import tempfile

os.environ["LOY_DATA_DIR"] = tempfile.mkdtemp(prefix="loy_test_data_")
