import hashlib, os, struct, subprocess, tempfile, zipfile, zlib

JAVA = "/usr/lib/jvm/java-27-openjdk/bin/java"
JAVAC = "/usr/lib/jvm/java-27-openjdk/bin/javac"
D8_JAR = os.environ.get("ANDROID_SDK_ROOT", os.path.expanduser("~/Android/Sdk")) + "/build-tools/36.0.0/lib/d8.jar"
APKSIGNER_JAR = os.environ.get("ANDROID_SDK_ROOT", os.path.expanduser("~/Android/Sdk")) + "/build-tools/36.0.0/lib/apksigner.jar"
ZIPALIGN = os.environ.get("ANDROID_SDK_ROOT", os.path.expanduser("~/Android/Sdk")) + "/build-tools/36.0.0/zipalign"
AAPT2 = os.environ.get("ANDROID_SDK_ROOT", os.path.expanduser("~/Android/Sdk")) + "/build-tools/36.0.0/aapt2"
DEXDUMP = os.environ.get("ANDROID_SDK_ROOT", os.path.expanduser("~/Android/Sdk")) + "/build-tools/36.0.0/dexdump"
ANDROID_JAR = os.environ.get("ANDROID_SDK_ROOT", os.path.expanduser("~/Android/Sdk")) + "/platforms/android-34/android.jar"

SRC_APK = os.environ.get("WORK_DIR", ".") + "/pulled/CameraLite.apk"
OUT_APK = os.environ.get("WORK_DIR", ".") + "/build/patched_files/CameraLite.apk"
KS_PATH = os.environ.get("WORK_DIR", ".") + "/lights_app/release.jks"

def read_uleb128(buf, pos):
    result = 0
    shift = 0
    while True:
        b = buf[pos]
        pos += 1
        result |= (b & 0x7f) << shift
        if (b & 0x80) == 0:
            return result, pos
        shift += 7

class DexParser:
    def __init__(self, data: bytes):
        self.dex = bytearray(data)
        self.str_cnt, self.str_off = struct.unpack_from("<II", data, 56)
        self.typ_cnt, self.typ_off = struct.unpack_from("<II", data, 64)
        self.pro_cnt, self.pro_off = struct.unpack_from("<II", data, 72)
        self.fld_cnt, self.fld_off = struct.unpack_from("<II", data, 80)
        self.mtd_cnt, self.mtd_off = struct.unpack_from("<II", data, 88)
        self.cls_cnt, self.cls_off = struct.unpack_from("<II", data, 96)

        self.strings = []
        self.str_to_idx = {}
        for i in range(self.str_cnt):
            off = struct.unpack_from("<I", data, self.str_off + i * 4)[0]
            _, pos = read_uleb128(data, off)
            end = data.index(0, pos)
            s = data[pos:end].decode("utf-8", "replace")
            self.strings.append(s)
            if s not in self.str_to_idx:
                self.str_to_idx[s] = i

        self.types = [self.strings[struct.unpack_from("<I", data, self.typ_off + i * 4)[0]] for i in range(self.typ_cnt)]
        self.type_to_idx = {t: i for i, t in enumerate(self.types)}

        self.methods = {}
        self.method_list = []
        for i in range(self.mtd_cnt):
            c_idx, p_idx, n_idx = struct.unpack_from("<HHI", data, self.mtd_off + i * 8)
            cname = self.types[c_idx]
            mname = self.strings[n_idx]
            _, r_idx, param_off = struct.unpack_from("<III", data, self.pro_off + p_idx * 12)
            rtype = self.types[r_idx]
            params = []
            if param_off:
                sz = struct.unpack_from("<I", data, param_off)[0]
                for j in range(sz):
                    t_idx = struct.unpack_from("<H", data, param_off + 4 + j * 2)[0]
                    params.append(self.types[t_idx])
            sig = f"{cname}->{mname}({''.join(params)}){rtype}"
            self.methods[sig] = i
            self.method_list.append(sig)

        self.fields = {}
        for i in range(self.fld_cnt):
            c_idx, t_idx, n_idx = struct.unpack_from("<HHI", data, self.fld_off + i * 8)
            fsig = f"{self.types[c_idx]}->{self.strings[n_idx]}:{self.types[t_idx]}"
            self.fields[fsig] = i

        self.code_offs = {}
        for i in range(self.cls_cnt):
            c_idx, _, _, _, _, _, cdata_off, _ = struct.unpack_from("<IIIIIIII", data, self.cls_off + i * 32)
            if cdata_off == 0:
                continue
            pos = cdata_off
            sf_sz, pos = read_uleb128(data, pos)
            if_sz, pos = read_uleb128(data, pos)
            dm_sz, pos = read_uleb128(data, pos)
            vm_sz, pos = read_uleb128(data, pos)
            for _ in range(sf_sz + if_sz):
                _, pos = read_uleb128(data, pos)
                _, pos = read_uleb128(data, pos)
            for mcount in (dm_sz, vm_sz):
                midx = 0
                for _ in range(mcount):
                    diff, pos = read_uleb128(data, pos)
                    midx += diff
                    _, pos = read_uleb128(data, pos)
                    coff, pos = read_uleb128(data, pos)
                    if coff:
                        self.code_offs[self.method_list[midx]] = coff

    def finalize(self) -> bytes:
        self.dex[12:32] = hashlib.sha1(self.dex[32:]).digest()
        struct.pack_into("<I", self.dex, 8, zlib.adler32(self.dex[12:]) & 0xffffffff)
        return bytes(self.dex)

def patch_axml_string(axml: bytes, old_s: str, new_s: str) -> bytes:
    b = bytearray(axml)
    pat16 = struct.pack("<H", len(old_s)) + old_s.encode("utf-16le") + b"\x00\x00"
    idx = b.find(pat16)
    assert idx != -1, f"{old_s} not found in AXML"
    rep16 = struct.pack("<H", len(new_s)) + new_s.encode("utf-16le") + b"\x00\x00"
    rep16 += b"\x00" * (len(pat16) - len(rep16))
    b[idx:idx+len(pat16)] = rep16
    return bytes(b)

with tempfile.TemporaryDirectory() as td:
    subprocess.check_call([JAVAC, "--release", "11", "-cp", ANDROID_JAR, "-d", td, os.environ.get("WORK_DIR", ".") + "/cam_patch/CamHook.java"])
    hook_cls = os.path.join(td, "com/jellystar/camhook/CamHook.class")

    with zipfile.ZipFile(SRC_APK) as zf:
        manifest_patched = patch_axml_string(zf.read("AndroidManifest.xml"), "com.snapchat.android", "org.fossify.gallery")
        dex1_raw = zf.read("classes.dex")
        dex2_raw = zf.read("classes2.dex")
        dex3_raw = zf.read("classes3.dex")

    # --- 1. Patch classes.dex in-place ---
    # Keep Camera2 HAL ID list untouched so Ldbz computes camcorder aspect ratios for Video mode!
    dp1 = DexParser(dex1_raw)
    set_vis_mtd = dp1.methods["Landroid/view/View;->setVisibility(I)V"]

    # 1a) Hide side_switch_camera_button (0x7f0a035c) in Lcza;->aj
    patched_sw = False
    for sig, coff in dp1.code_offs.items():
        if sig.startswith("Lcza;->aj("):
            _, _, _, _, _, isz = struct.unpack_from("<HHHHII", dp1.dex, coff)
            words = list(struct.unpack_from(f"<{isz}H", dp1.dex, coff + 16))
            for k in range(len(words) - 15):
                if words[k] == 0x0314 and words[k+1] == 0x035c and words[k+2] == 0x7f0a:
                    print(f"Found 0x7f0a035c in {sig} at unit {hex(k)}")
                    rep = [
                        0x0238, 0x0007,                 # if-eqz v2, +7 (0x56 + 7 = 0x5d)
                        0x0313, 0x0008,                 # const/16 v3, 8 (View.GONE)
                        0x206e, set_vis_mtd, 0x0032,    # invoke-virtual {v2, v3}, View.setVisibility(I)V
                        0x0000, 0x0000,                 # nop (0x5d), nop (0x5e)
                    ]
                    assert len(rep) == 9
                    words[k+7:k+16] = rep
                    struct.pack_into(f"<{isz}H", dp1.dex, coff + 16, *words)
                    patched_sw = True
                    break
    assert patched_sw

    # 1b) Lddw;->d()Z -> return false (hide empty GMS-only Color Filters flag)
    coff_ddwd = dp1.code_offs["Lddw;->d()Z"]
    regs, ins, outs, tries, _, isz = struct.unpack_from("<HHHHII", dp1.dex, coff_ddwd)
    assert tries == 0
    struct.pack_into("<HHHHII", dp1.dex, coff_ddwd, regs, ins, 0, 0, 0, isz)
    ddwd_insns = [0x0012, 0x000f] + [0x0000] * (isz - 2)
    struct.pack_into(f"<{isz}H", dp1.dex, coff_ddwd + 16, *ddwd_insns)
    print("Patched Lddw.d (empty GMS Color Filters flag) -> false")

    # 1c) Lcsu;->J -> skip adding Lcuq.f (Filters) to INITIAL_MODES_KEY
    m_sg_bool1 = dp1.methods["Lsgcam/modifiedcodes;->GetBoolean()Z"]
    f_cuq_d = dp1.fields["Lcuq;->d:Lcuq;"]
    patched_csu = False
    for sig, coff in dp1.code_offs.items():
        if sig.startswith("Lcsu;->J("):
            _, _, _, _, _, isz = struct.unpack_from("<HHHHII", dp1.dex, coff)
            words = list(struct.unpack_from(f"<{isz}H", dp1.dex, coff + 16))
            for k in range(len(words) - 25):
                if words[k] == 0x0071 and words[k+1] == m_sg_bool1 and words[k+2] == 0x0000 and words[k+3] == 0x040a:
                    target = k + 0x15
                    assert words[target] == 0x0362 and words[target+1] == f_cuq_d, f"Unexpected target at {hex(target)}: {hex(words[target])}"
                    words[k:k+4] = [0x1528, 0x0000, 0x0000, 0x0000]  # goto +0x15 (to sget-object v3, Lcuq.d), nop*3
                    struct.pack_into(f"<{isz}H", dp1.dex, coff + 16, *words)
                    patched_csu = True
                    print(f"Patched {sig} at unit {hex(k)} -> goto +0x15 (skip Lcuq.f Filters tab)")
                    break
    assert patched_csu

    dex1_patched = dp1.finalize()

    # --- 2. Keep classes3.dex untouched so all Camera2 / Camcorder profiles initialize cleanly ---
    dex3_patched = dex3_raw

    # --- 3. Merge CamHook into classes2.dex via D8 and patch ---
    d2_in = os.path.join(td, "d2_in.dex")
    open(d2_in, "wb").write(dex2_raw)
    d2_out_dir = os.path.join(td, "d2_out")
    os.makedirs(d2_out_dir)
    subprocess.check_call([JAVA, "-cp", D8_JAR, "com.android.tools.r8.D8", "--min-api", "26", "--output", d2_out_dir, d2_in, hook_cls])
    dex2_merged = open(os.path.join(d2_out_dir, "classes.dex"), "rb").read()

    dp2 = DexParser(dex2_merged)
    m_gal  = dp2.methods["Lcom/jellystar/camhook/CamHook;->buildGalleryIntent(Ljava/lang/Object;Ljava/lang/Object;)Landroid/content/Intent;"]
    m_fb   = dp2.methods["Lcom/jellystar/camhook/CamHook;->buildFallbackIntent(Ljava/lang/Object;)Landroid/content/Intent;"]
    f_gjq_c = dp2.fields["Lgjq;->c:Ljava/lang/Object;"]
    f_dwo_a = dp2.fields["Ldwo;->a:Ljava/lang/Object;"]
    f_edo_d = dp2.fields["Ledo;->d:Z"]

    # 3a) Lgjq;->o(Lj$/util/Optional;)Landroid/content/Intent;
    coff_gjqo = dp2.code_offs["Lgjq;->o(Lj$/util/Optional;)Landroid/content/Intent;"]
    regs, ins, outs, tries, dbg, isz = struct.unpack_from("<HHHHII", dp2.dex, coff_gjqo)
    assert tries == 0 and regs == 7 and ins == 2
    struct.pack_into("<HHHHII", dp2.dex, coff_gjqo, regs, ins, max(outs, 2), 0, 0, isz)
    gjqo_insns = [
        0x5054, f_gjq_c,        # iget-object v0, v5, Lgjq;->c:Ljava/lang/Object;
        0x2071, m_gal, 0x0060,  # invoke-static {v0, v6}, CamHook.buildGalleryIntent(Object, Object)Intent
        0x000c,                 # move-result-object v0
        0x0011,                 # return-object v0
    ]
    gjqo_insns += [0x0000] * (isz - len(gjqo_insns))
    struct.pack_into(f"<{isz}H", dp2.dex, coff_gjqo + 16, *gjqo_insns)
    print("Patched Lgjq.o -> CamHook.buildGalleryIntent")

    # 3b) Ldty$g -> jump directly to Lgjq.o call, skipping isEmpty() abort and photosgo/photos check!
    m_gjq_o = dp2.methods["Lgjq;->o(Lj$/util/Optional;)Landroid/content/Intent;"]
    patched_dtyg = False
    for sig, coff in dp2.code_offs.items():
        if sig.startswith("Ldty$g;->"):
            _, _, _, _, _, isz = struct.unpack_from("<HHHHII", dp2.dex, coff)
            words = list(struct.unpack_from(f"<{isz}H", dp2.dex, coff + 16))
            for k in range(len(words) - 2):
                if words[k] == 0x206e and words[k+1] == m_gjq_o:
                    for j in range(max(0, k - 0x30), k):
                        if words[j] == 0x0539 and words[j+1] == 0x006d:
                            rel = k - j
                            assert 0 < rel < 128
                            words[j] = (rel << 8) | 0x28    # goto +rel
                            words[j+1] = 0x0000             # nop
                            struct.pack_into(f"<{isz}H", dp2.dex, coff + 16, *words)
                            patched_dtyg = True
                            print(f"Patched {sig} at unit {hex(j)} -> goto +{hex(rel)} (lands on {hex(k)})")
                            break
    assert patched_dtyg

    # 3c) Ldwo;->f(Ljava/lang/String;)Landroid/content/Intent;
    coff_dwof = dp2.code_offs["Ldwo;->f(Ljava/lang/String;)Landroid/content/Intent;"]
    regs, ins, outs, tries, dbg, isz = struct.unpack_from("<HHHHII", dp2.dex, coff_dwof)
    assert tries == 0 and regs == 8 and ins == 2
    struct.pack_into("<HHHHII", dp2.dex, coff_dwof, regs, ins, max(outs, 2), 0, 0, isz)
    dwof_insns = [
        0x6054, f_dwo_a,        # iget-object v0, v6, Ldwo;->a:Ljava/lang/Object;
        0x1071, m_fb, 0x0000,   # invoke-static {v0}, CamHook.buildFallbackIntent(Object)Intent
        0x000c,                 # move-result-object v0
        0x0011,                 # return-object v0
    ]
    dwof_insns += [0x0000] * (isz - len(dwof_insns))
    struct.pack_into(f"<{isz}H", dp2.dex, coff_dwof + 16, *dwof_insns)
    print("Patched Ldwo.f -> CamHook.buildFallbackIntent")

    # 3d) Ledr;->f()V -> force LaunchSnapchatButtonView visibility flag v1 = 0 (false)
    coff_edrf = dp2.code_offs["Ledr;->f()V"]
    _, _, _, _, _, isz = struct.unpack_from("<HHHHII", dp2.dex, coff_edrf)
    words = list(struct.unpack_from(f"<{isz}H", dp2.dex, coff_edrf + 16))
    patched_snap = False
    for k in range(len(words) - 1):
        if words[k] == 0x1155 and words[k+1] == f_edo_d:
            words[k] = 0x0112       # const/4 v1, 0
            words[k+1] = 0x0000     # nop
            patched_snap = True
            print("Patched Ledr.f Snapchat button visibility -> false at unit", hex(k))
            break
    assert patched_snap
    struct.pack_into(f"<{isz}H", dp2.dex, coff_edrf + 16, *words)

    # 3e) Ldwc;->a()Z -> return false (disable Snapchat mode & start_middle_button in all modes)
    coff_dwca = dp2.code_offs["Ldwc;->a()Z"]
    regs, ins, outs, tries, _, isz = struct.unpack_from("<HHHHII", dp2.dex, coff_dwca)
    assert tries == 0
    struct.pack_into("<HHHHII", dp2.dex, coff_dwca, regs, ins, 0, 0, 0, isz)
    dwca_insns = [0x0012, 0x000f] + [0x0000] * (isz - 2)
    struct.pack_into(f"<{isz}H", dp2.dex, coff_dwca + 16, *dwca_insns)
    print("Patched Ldwc.a (Snapchat master flag) -> false")

    # 3f) Ldty;->q()Z -> return false (disable Snapchat discovery tooltip & nudge ring)
    coff_dtyq = dp2.code_offs["Ldty;->q()Z"]
    regs, ins, outs, tries, _, isz = struct.unpack_from("<HHHHII", dp2.dex, coff_dtyq)
    assert tries == 0
    struct.pack_into("<HHHHII", dp2.dex, coff_dtyq, regs, ins, 0, 0, 0, isz)
    dtyq_insns = [0x0012, 0x000f] + [0x0000] * (isz - 2)
    struct.pack_into(f"<{isz}H", dp2.dex, coff_dtyq + 16, *dtyq_insns)
    print("Patched Ldty.q (Snapchat discovery tooltip) -> false")

    # 3g) Ldua;->h()Ljtl; -> set Ldts.b = false (hide start_button "Switch to front camera" in all modes)
    f_ldts_b = dp2.fields["Ldts;->b:Z"]
    coff_duah = dp2.code_offs["Ldua;->h()Ljtl;"]
    _, _, _, _, _, isz = struct.unpack_from("<HHHHII", dp2.dex, coff_duah)
    words = list(struct.unpack_from(f"<{isz}H", dp2.dex, coff_duah + 16))
    patched_duah = False
    for k in range(len(words) - 1):
        if words[k] == 0x145c and words[k+1] == f_ldts_b:
            words[k] = 0x125c
            patched_duah = True
            print("Patched Ldua.h front camera switch button visibility -> false at unit", hex(k))
            break
    assert patched_duah
    struct.pack_into(f"<{isz}H", dp2.dex, coff_duah + 16, *words)

    dex2_patched = dp2.finalize()

    for lbl, db in [("dex2", dex2_patched), ("dex3", dex3_patched)]:
        chk = os.path.join(td, f"{lbl}.dex")
        open(chk, "wb").write(db)
        subprocess.check_call([DEXDUMP, "-c", chk], stdout=subprocess.DEVNULL)
        print(f"dexdump -c passed on {lbl}")

    # Repack CameraLite.apk
    unaligned_apk = os.path.join(td, "unaligned.apk")
    with zipfile.ZipFile(SRC_APK, "r") as zin, zipfile.ZipFile(unaligned_apk, "w") as zout:
        for zi in zin.infolist():
            fn = zi.filename
            if fn.startswith("META-INF/") and (fn.endswith(".SF") or fn.endswith(".RSA") or fn.endswith(".DSA") or fn == "META-INF/MANIFEST.MF"):
                continue
            if fn.startswith("lib/armeabi-v7a/"):
                continue
            nzi = zipfile.ZipInfo(fn, date_time=zi.date_time)
            if fn == "resources.arsc" or fn.endswith(".so"):
                nzi.compress_type = zipfile.ZIP_STORED
            else:
                nzi.compress_type = zi.compress_type
            nzi.external_attr = zi.external_attr
            if fn == "AndroidManifest.xml":
                data = manifest_patched
            elif fn == "classes.dex":
                data = dex1_patched
            elif fn == "classes2.dex":
                data = dex2_patched
            elif fn == "classes3.dex":
                data = dex3_patched
            else:
                data = zin.read(fn)
            zout.writestr(nzi, data)

    aligned_apk = os.path.join(td, "aligned.apk")
    subprocess.check_call([ZIPALIGN, "-f", "-p", "4", unaligned_apk, aligned_apk])
    subprocess.check_call([
        JAVA, "-jar", APKSIGNER_JAR, "sign",
        "--ks", KS_PATH,
        "--ks-key-alias", "jellystar",
        "--ks-pass", "pass:" + os.environ.get("KEYSTORE_PASS", "changeme"),
        "--key-pass", "pass:" + os.environ.get("KEYSTORE_PASS", "changeme"),
        "--out", OUT_APK,
        aligned_apk
    ])
    subprocess.check_call([JAVA, "-jar", APKSIGNER_JAR, "verify", OUT_APK])
    man_dump = subprocess.check_output([AAPT2, "dump", "xmltree", OUT_APK, "--file", "AndroidManifest.xml"]).decode()
    assert "org.fossify.gallery" in man_dump and "com.snapchat.android" not in man_dump
    print("SUCCESS! Built & signed patched CameraLite.apk:", os.path.getsize(OUT_APK), "bytes")
