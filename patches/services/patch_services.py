#!/usr/bin/env python3
import hashlib
import os
import shutil
import struct
import subprocess
import tempfile
import zipfile
import zlib

SERVICES_JAR = os.environ.get("WORK_DIR", ".") + "/build/patched_files/services.jar"
BACKUP_JAR = os.environ.get("WORK_DIR", ".") + "/build/patched_files/services.jar.v8.bak"
DEXDUMP = os.environ.get("ANDROID_SDK_ROOT", os.path.expanduser("~/Android/Sdk")) + "/build-tools/36.0.0/dexdump"

if not os.path.exists(BACKUP_JAR):
    shutil.copy2(SERVICES_JAR, BACKUP_JAR)
    print("Created backup:", BACKUP_JAR)


def read_uleb128(buf, pos):
    result = 0
    shift = 0
    while True:
        b = buf[pos]
        pos += 1
        result |= (b & 0x7F) << shift
        if (b & 0x80) == 0:
            return result, pos
        shift += 7


with zipfile.ZipFile(BACKUP_JAR, "r") as zin:
    entries = [(info, zin.read(info.filename)) for info in zin.infolist()]

d2_orig = dict((info.filename, data) for info, data in entries)["classes2.dex"]
dex = bytearray(d2_orig)

str_cnt, str_off = struct.unpack_from("<II", dex, 56)
typ_cnt, typ_off = struct.unpack_from("<II", dex, 64)
pro_cnt, pro_off = struct.unpack_from("<II", dex, 72)
fld_cnt, fld_off = struct.unpack_from("<II", dex, 80)
mtd_cnt, mtd_off = struct.unpack_from("<II", dex, 88)
cls_cnt, cls_off = struct.unpack_from("<II", dex, 96)

strings = []
for i in range(str_cnt):
    off = struct.unpack_from("<I", dex, str_off + i * 4)[0]
    _, pos = read_uleb128(dex, off)
    end = dex.index(0, pos)
    strings.append(dex[pos:end].decode("utf-8", "replace"))

types = [strings[struct.unpack_from("<I", dex, typ_off + i * 4)[0]] for i in range(typ_cnt)]

methods = {}
method_list = []
for i in range(mtd_cnt):
    c_idx, p_idx, n_idx = struct.unpack_from("<HHI", dex, mtd_off + i * 8)
    _, r_idx, param_off = struct.unpack_from("<III", dex, pro_off + p_idx * 12)
    params = []
    if param_off:
        sz = struct.unpack_from("<I", dex, param_off)[0]
        for j in range(sz):
            params.append(types[struct.unpack_from("<H", dex, param_off + 4 + j * 2)[0]])
    sig = f"{types[c_idx]}->{strings[n_idx]}({''.join(params)}){types[r_idx]}"
    methods[sig] = i
    method_list.append(sig)

target_sig = (
    "Lcom/android/server/permission/access/permission/AppIdPermissionPolicy;"
    "->shouldGrantPermissionBySignature("
    "Lcom/android/server/permission/access/MutateStateScope;"
    "Lcom/android/server/pm/pkg/PackageState;"
    "Lcom/android/server/permission/access/permission/Permission;)Z"
)

target_coff = None
for i in range(cls_cnt):
    c_idx, _, _, _, _, _, cdata_off, _ = struct.unpack_from("<IIIIIIII", dex, cls_off + i * 32)
    if types[c_idx] != "Lcom/android/server/permission/access/permission/AppIdPermissionPolicy;" or cdata_off == 0:
        continue
    pos = cdata_off
    sf_sz, pos = read_uleb128(dex, pos)
    if_sz, pos = read_uleb128(dex, pos)
    dm_sz, pos = read_uleb128(dex, pos)
    vm_sz, pos = read_uleb128(dex, pos)
    for _ in range(sf_sz + if_sz):
        _, pos = read_uleb128(dex, pos)
        _, pos = read_uleb128(dex, pos)
    for mcount in (dm_sz, vm_sz):
        midx = 0
        for _ in range(mcount):
            diff, pos = read_uleb128(dex, pos)
            midx += diff
            _, pos = read_uleb128(dex, pos)
            coff, pos = read_uleb128(dex, pos)
            if method_list[midx] == target_sig:
                target_coff = coff

assert target_coff is not None, "Target method not found!"
regs, ins, outs, tries, dbg, isz = struct.unpack_from("<HHHHII", dex, target_coff)
print(f"Found shouldGrantPermissionBySignature at {hex(target_coff)}: regs={regs}, ins={ins}, outs={outs}, tries={tries}, isz={isz}")
assert regs == 12 and ins == 4 and tries == 0 and isz == 265

words = list(struct.unpack_from(f"<{isz}H", dex, target_coff + 16))
assert words[0x54] == 0x0512  # const/4 v5, 0
assert words[0x55] == 0x1612  # const/4 v6, 1
assert words[0x6D] == 0x050F  # return v5
assert words[0xC7] == 0x0962  # sget-object v9, LOG_TAG
assert words[0xF1] == 0x0A1A  # const-string v10, ") not in signature permission allowlist"
assert words[0xFA] == 0x2071  # invoke-static {v9, v10}, Slog.w
assert words[0xFD] == 0x0071  # invoke-static {}, Build.isDebuggable

str_not_allow = words[0xF2]
slog_w_mtd = words[0xFB]
m_is_system = methods["Lcom/android/server/pm/pkg/PackageState;->isSystem()Z"]
m_is_updated = methods["Lcom/android/server/pm/pkg/PackageState;->isUpdatedSystemApp()Z"]
m_get_pkg = methods["Lcom/android/server/pm/pkg/PackageState;->getPackageName()Ljava/lang/String;"]
m_str_len = methods["Ljava/lang/String;->length()I"]
m_str_hash = methods["Ljava/lang/String;->hashCode()I"]

# 1. At 0x6d (signature mismatch): jump to 0xcf (+0x62)
words[0x6D] = 0x6228  # goto +0x62 -> 0x00cf

# 2. Compact 0xc7..0xfc Slog.w block into 0xc7..0xce (8 units), jumping to 0xfd (+0x2f)
compact_slog = [
    words[0xC7], words[0xC8],        # 00c7: sget-object v9, LOG_TAG
    0x0A1A, str_not_allow,           # 00c9: const-string v10, ") not in signature permission allowlist"
    0x2071, slog_w_mtd, 0x00A9,      # 00cb: invoke-static {v9, v10}, Slog.w(String, String)I
    0x2F28,                          # 00ce: goto +0x2f -> 0x00fd
]
assert len(compact_slog) == 8
words[0xC7:0xCF] = compact_slog

# 3. At 0xcf..0xfc (46 units): allow ONLY immutable ROM system com.android.launcher3 (len=21, hash=0xd69094a7)
subroutine = [
    0x1072, m_is_system, 0x000A,     # 00cf: invoke-interface {v10}, PackageState.isSystem()Z
    0x000A,                          # 00d2: move-result v0
    0x0038, 0x001E,                  # 00d3: if-eqz v0, +0x1e -> 0x00f1 (return v5)
    0x1072, m_is_updated, 0x000A,    # 00d5: invoke-interface {v10}, PackageState.isUpdatedSystemApp()Z
    0x000A,                          # 00d8: move-result v0
    0x0039, 0x0018,                  # 00d9: if-nez v0, +0x18 -> 0x00f1 (return v5)
    0x1072, m_get_pkg, 0x000A,       # 00db: invoke-interface {v10}, PackageState.getPackageName()Ljava/lang/String;
    0x000C,                          # 00de: move-result-object v0
    0x106E, m_str_len, 0x0000,       # 00df: invoke-virtual {v0}, String.length()I
    0x010A,                          # 00e2: move-result v1
    0x0213, 0x0015,                  # 00e3: const/16 v2, 21
    0x2133, 0x000C,                  # 00e5: if-ne v1, v2, +0x0c -> 0x00f1 (return v5)
    0x106E, m_str_hash, 0x0000,      # 00e7: invoke-virtual {v0}, String.hashCode()I
    0x000A,                          # 00ea: move-result v0
    0x0114, 0x94A7, 0xD690,          # 00eb: const v1, 0xd69094a7 ("com.android.launcher3".hashCode())
    0x1033, 0x0003,                  # 00ee: if-ne v0, v1, +0x03 -> 0x00f1 (return v5)
    0x060F,                          # 00f0: return v6 (true)
    0x050F,                          # 00f1: return v5 (false)
]
assert len(subroutine) == 35
subroutine += [0x0000] * (46 - len(subroutine))
assert len(subroutine) == 46
words[0xCF:0xFD] = subroutine

# Clear debug_info_off on this modified method and write instructions back
struct.pack_into("<HHHHII", dex, target_coff, regs, ins, outs, tries, 0, isz)
struct.pack_into(f"<{isz}H", dex, target_coff + 16, *words)

# Recompute SHA-1 signature and Adler32 checksum
dex[12:32] = hashlib.sha1(dex[32:]).digest()
struct.pack_into("<I", dex, 8, zlib.adler32(dex[12:]) & 0xFFFFFFFF)
assert len(dex) == len(d2_orig), "classes2.dex size changed!"

with tempfile.TemporaryDirectory() as td:
    test_dex = os.path.join(td, "classes2.dex")
    with open(test_dex, "wb") as f:
        f.write(dex)
    # Verify header & bytecode via dexdump
    subprocess.check_call([DEXDUMP, "-c", test_dex], stdout=subprocess.DEVNULL)
    dump = subprocess.check_output([DEXDUMP, "-d", test_dex], text=True, errors="ignore")
    idx = dump.find("name          : 'shouldGrantPermissionBySignature'")
    nm = dump.find("    #", idx + 40)
    print("=== Verified dexdump of patched shouldGrantPermissionBySignature ===")
    print(dump[idx - 60 : nm])

    out_tmp = os.path.join(td, "services.jar")
    with zipfile.ZipFile(out_tmp, "w") as zout:
        for info, data in entries:
            zi = zipfile.ZipInfo(filename=info.filename, date_time=info.date_time)
            zi.compress_type = info.compress_type
            zi.external_attr = info.external_attr
            zi.extra = info.extra
            payload = bytes(dex) if info.filename == "classes2.dex" else data
            zout.writestr(zi, payload)
    shutil.move(out_tmp, SERVICES_JAR)
    os.chmod(SERVICES_JAR, 0o644)

print("Successfully patched services.jar:", os.path.getsize(SERVICES_JAR), "bytes")
