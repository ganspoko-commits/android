"""Line-based request/reply transport for explicitly approved web projects."""
import json
import sys


def serve(methods):
    """Expose just the named handlers. Each takes a single JSON value."""
    for line in sys.stdin:
        reply = {}
        try:
            request = json.loads(line)
            reply["id"] = request["id"]
            result = methods[request["method"]](request.get("params"))
            payload = json.dumps(dict(reply, result=result), allow_nan=False)
        except Exception as error:
            payload = json.dumps(dict(reply, error=f"{type(error).__name__}: {error}"))
        print("@base:" + payload, flush=True)
