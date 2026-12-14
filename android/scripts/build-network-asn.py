"""Build the offline network index from manually downloaded publisher snapshots."""
import argparse
import csv
import gzip
import hashlib
import io
import ipaddress
import json
from pathlib import Path
import struct
import re

parser = argparse.ArgumentParser()
parser.add_argument("month", help="DB-IP month, YYYY-MM")
parser.add_argument("sha1", help="published SHA1 of the uncompressed CSV")
parser.add_argument("csv_gz", type=Path)
parser.add_argument("google", type=Path)
parser.add_argument("azure", type=Path, help="ServiceTags_Public_YYYYMMDD.json")
args = parser.parse_args()
if not re.fullmatch(r"20\d\d-(0[1-9]|1[0-2])", args.month):
    parser.error("invalid month")
if not re.fullmatch(r"ServiceTags_Public_\d{8}\.json", args.azure.name):
    parser.error("keep the published Azure filename")
csv_bytes = gzip.decompress(args.csv_gz.read_bytes())
if hashlib.sha1(csv_bytes).hexdigest() != args.sha1.lower():
    parser.error("DB-IP checksum mismatch")
google = json.loads(args.google.read_text(encoding="utf-8-sig"))
azure = json.loads(args.azure.read_text(encoding="utf-8-sig"))
pool = bytearray()
offsets = {}
tables = [bytearray() for _ in range(4)]
last = [b""] * 4
counts = [0] * 4


def append(table, start, end, value):
    if len(start) != len(end) or start > end or start <= last[table]:
        raise ValueError("overlapping or unordered ranges")
    last[table] = end
    tables[table].extend(start + end + struct.pack(">I", value))
    counts[table] += 1


for start, end, number, org in csv.reader(io.StringIO(csv_bytes.decode("utf-8-sig"))):
    key = int(number), org.strip()
    if not 0 < key[0] <= 0xffffffff:
        raise ValueError("invalid ASN")
    if key not in offsets:
        offsets[key] = len(pool)
        name = key[1].encode()
        pool.extend(struct.pack(">IH", key[0], len(name)) + name)
    append(int(":" in start), ipaddress.ip_address(start).packed,
           ipaddress.ip_address(end).packed, offsets[key])

gcp = [p.get("ipv4Prefix") or p["ipv6Prefix"] for p in google["prefixes"] if p["service"] == "Google Cloud"]
az = next(tag["properties"]["addressPrefixes"] for tag in azure["values"] if tag["name"] == "AzureCloud")
if not gcp or not az:
    raise ValueError("missing cloud ranges")
ranges = []
for provider, prefixes in [(1, gcp), (2, az)]:
    for prefix in prefixes:
        net = ipaddress.ip_network(prefix)
        ranges.append((net.network_address.packed, net.broadcast_address.packed, provider))
for start, end, provider in sorted(ranges):
    append(2 if len(start) == 4 else 3, start, end, provider)
if min(counts) == 0:
    raise ValueError("incomplete IPv4/IPv6 data")

# SHA-256 followed by format, DB-IP month, table sizes, fixed-width records and string pool.
header = struct.pack(">4s5I", b"ASN1", int(args.month.replace("-", "")), *counts)
payload = b"".join([header, *tables, pool])
asset = Path(__file__).resolve().parents[1] / "app/src/main/assets/network-asn.gzip"
tmp = asset.with_suffix(".tmp")
tmp.write_bytes(gzip.compress(hashlib.sha256(payload).digest() + payload, compresslevel=9, mtime=0))
tmp.replace(asset)
print("ranges", counts, "raw", len(payload), "compressed", asset.stat().st_size)
for path in [args.csv_gz, args.google, args.azure, asset]:
    print(path.name, hashlib.sha256(path.read_bytes()).hexdigest())
print("Google snapshot", google["creationTime"])
