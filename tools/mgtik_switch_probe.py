#!/usr/bin/env python3
"""MGTik switching capability probe for RouterOS (binary API). Read-only: print/monitor only.

Usage: python mgtik_switch_probe.py 192.168.88.1 admin [--port 8728] [--mask-mac]
The password is prompted and never stored. Result: mgtik_probe.json
"""
import argparse, getpass, json, re, socket, time


def enc(n):
    if n < 0x80: return bytes([n])
    if n < 0x4000: return (n | 0x8000).to_bytes(2, "big")
    if n < 0x200000: return (n | 0xC00000).to_bytes(3, "big")
    return (n | 0xE0000000).to_bytes(4, "big")


def read_exact(f, n):
    data = f.read(n)
    if len(data) != n: raise ConnectionError("connection closed")
    return data


def read_len(f):
    b = read_exact(f, 1)[0]
    for mask, flag, extra in ((0x80, 0, 0), (0xC0, 0x80, 1), (0xE0, 0xC0, 2), (0xF0, 0xE0, 3)):
        if b & mask == flag:
            v = b & (~mask & 0xFF)
            for x in read_exact(f, extra): v = v << 8 | x
            return v
    return int.from_bytes(read_exact(f, 4), "big")


class Api:
    def __init__(self, host, port):
        self.s = socket.create_connection((host, port), timeout=15)
        self.f = self.s.makefile("rb")

    def talk(self, words):
        out = b"".join(enc(len(w.encode())) + w.encode() for w in words) + b"\0"
        self.s.sendall(out)
        rows, trap = [], None
        while True:
            sentence = []
            while (n := read_len(self.f)):
                sentence.append(read_exact(self.f, n).decode("utf-8", "replace"))
            if not sentence: continue
            attrs = dict(w[1:].split("=", 1) for w in sentence[1:] if w.startswith("=") and "=" in w[1:])
            if sentence[0] == "!re": rows.append(attrs)
            elif sentence[0] == "!trap": trap = trap or attrs.get("message", "trap")
            elif sentence[0] == "!fatal": raise ConnectionError(" ".join(sentence[1:]))
            elif sentence[0] == "!done": return rows, trap


def main():
    p = argparse.ArgumentParser()
    p.add_argument("host"); p.add_argument("user")
    p.add_argument("--port", type=int, default=8728)
    p.add_argument("--mask-mac", action="store_true", help="hide the last 3 bytes of MAC addresses")
    a = p.parse_args()
    api = Api(a.host, a.port)
    _, trap = api.talk(["/login", "=name=" + a.user, "=password=" + getpass.getpass()])
    if trap: raise SystemExit("login failed: " + trap)
    report = {}

    def run(name, *words):
        started = time.monotonic()
        rows, trap = api.talk(list(words))
        ms = round((time.monotonic() - started) * 1000)
        report[name] = {"command": list(words), "ok": trap is None, "error": trap, "ms": ms,
                        "rows": len(rows), "fields": sorted({k for r in rows for k in r}), "data": rows}
        print(f"{'OK  ' if trap is None else 'FAIL'} {name}: {len(rows)} rows, {ms} ms" + (f" ({trap})" if trap else ""))
        return rows

    run("resource_before", "/system/resource/print")
    run("routerboard", "/system/routerboard/print")
    eth = run("ethernet", "/interface/ethernet/print")
    run("ethernet_stats", "/interface/ethernet/print", "=stats=")
    names = ",".join(r["name"] for r in eth if "name" in r)
    if names:
        run("ethernet_monitor", "/interface/ethernet/monitor", "=numbers=" + names, "=once=")
        run("traffic", "/interface/monitor-traffic", "=interface=" + names, "=once=")
    run("interfaces", "/interface/print")
    run("switch", "/interface/ethernet/switch/print")
    run("switch_port", "/interface/ethernet/switch/port/print")
    bridges = run("bridge", "/interface/bridge/print")
    ports = run("bridge_port", "/interface/bridge/port/print")
    for label, rows, path in (("bridge_monitor", bridges, "/interface/bridge/monitor"),
                              ("bridge_port_monitor", ports, "/interface/bridge/port/monitor")):
        ids = ",".join(r[".id"] for r in rows if ".id" in r)
        if ids: run(label, path, "=numbers=" + ids, "=once=")
    run("bridge_host", "/interface/bridge/host/print")
    run("bridge_vlan", "/interface/bridge/vlan/print")
    run("vlan", "/interface/vlan/print")
    run("neighbors", "/ip/neighbor/print")
    run("arp", "/ip/arp/print")
    run("leases", "/ip/dhcp-server/lease/print")
    # no community strings: only the global SNMP switch is read
    run("snmp", "/snmp/print", "=.proplist=enabled")
    run("poe", "/interface/ethernet/poe/print")
    run("user_groups", "/user/group/print")
    run("resource_after", "/system/resource/print")

    text = json.dumps(report, ensure_ascii=False, indent=1)
    if a.mask_mac:
        text = re.sub(r"\b((?:[0-9A-Fa-f]{2}:){3})(?:[0-9A-Fa-f]{2}:){2}[0-9A-Fa-f]{2}\b", r"\1XX:XX:XX", text)
    with open("mgtik_probe.json", "w", encoding="utf-8") as out:
        out.write(text)
    print("saved: mgtik_probe.json")


if __name__ == "__main__":
    main()
