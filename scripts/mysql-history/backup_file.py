"""加密或恢复小型开发库逻辑备份。密钥文件独立保管，不覆盖已有输出。"""
import argparse
import os
import sys
from pathlib import Path

from cryptography.hazmat.primitives.ciphers.aead import AESGCM

HEADER = b"wallace-whocool-dev/v1\n"


def transform(mode, key_path, source, target):
    if mode == "seal" and not key_path.exists():
        with key_path.open("xb") as key:
            key.write(AESGCM.generate_key(bit_length=256))
    cipher = AESGCM(key_path.read_bytes())
    data = source.read_bytes()
    if mode == "seal":
        nonce = os.urandom(12)
        result = HEADER + nonce + cipher.encrypt(nonce, data, HEADER)
    else:
        if not data.startswith(HEADER):
            raise ValueError("备份格式错误")
        start = len(HEADER)
        result = cipher.decrypt(data[start:start + 12], data[start + 12:], HEADER)
    # 认证通过后才创建恢复文件，避免把损坏的备份当成可用输出。
    with target.open("xb") as output:
        output.write(result)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=["seal", "open"])
    for name in ("key", "source", "target"):
        parser.add_argument(name, type=Path)
    args = parser.parse_args()
    os.umask(0o077)
    try:
        transform(args.mode, args.key, args.source, args.target)
    except Exception as error:
        sys.exit(f"备份文件处理失败。{type(error).__name__}")
