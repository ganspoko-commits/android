from base_bridge import serve
import base_core


def compute(numbers):
    return {"sum": sum(numbers), "crc": base_core.crc32("vendor/add.wasm")}


serve({"compute": compute})
