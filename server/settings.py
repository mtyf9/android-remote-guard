"""Server deployment settings."""
import os
import ipaddress
import json
from pathlib import Path

config_file = Path(__file__).resolve().parent.parent / "config.local.json"
TOOLS = config_file.parent / "server" / "scrcpy"
ADB = str(TOOLS / ("adb.exe" if os.name == "nt" else "adb"))
SCRCPY = str(TOOLS / ("scrcpy.exe" if os.name == "nt" else "scrcpy"))
settings = json.loads(config_file.read_text(encoding="utf-8-sig"))
DEVICE_NAME = settings["device_name"].strip()
DEVICE_SERIAL = settings["device_serial"].strip()
READ_POWER_VIA_ADB = settings.get("read_power_via_adb", False) is True
DEVICE = str(ipaddress.IPv4Address(settings["device_ip"])) + ":5555"
SERVER_IPS = [str(ipaddress.IPv4Address(value)) for value in settings["server_ips"]]
if not DEVICE_NAME or not SERVER_IPS or not DEVICE_SERIAL or DEVICE_SERIAL.startswith("REPLACE_"):
    raise ValueError("请先在 config.local.json 填写设备名称、实际序列号和服务端地址")
