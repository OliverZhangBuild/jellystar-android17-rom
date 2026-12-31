package com.jellystar.lights;

import android.content.Context;
import android.nfc.NdefMessage;
import android.nfc.NdefRecord;
import android.nfc.Tag;
import android.nfc.tech.IsoDep;
import android.nfc.tech.MifareClassic;
import android.nfc.tech.MifareUltralight;
import android.nfc.tech.Ndef;
import android.nfc.tech.NfcA;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Storage and 13.56MHz tag read/write helper for door access cards & NDEF tags.
 * Only operates when invoked explicitly from foreground reader mode dialogs.
 */
public final class NfcCardStore {
    private static final byte[][] DEFAULT_MIFARE_KEYS = new byte[][]{
        MifareClassic.KEY_DEFAULT,
        MifareClassic.KEY_MIFARE_APPLICATION_DIRECTORY,
        MifareClassic.KEY_NFC_FORUM,
        new byte[]{0, 0, 0, 0, 0, 0}
    };

    public static final class CardProfile {
        public final String id;
        public String name;
        public final String uidHex;
        public final String atqaHex;
        public final String sakHex;
        public final String techSummary;
        public final String sector0Hex;
        public final String ndefText;
        public final String hceAid;

        public CardProfile(String id, String name, String uidHex, String atqaHex, String sakHex,
                           String techSummary, String sector0Hex, String ndefText, String hceAid) {
            this.id = id;
            this.name = name;
            this.uidHex = uidHex;
            this.atqaHex = atqaHex;
            this.sakHex = sakHex;
            this.techSummary = techSummary;
            this.sector0Hex = sector0Hex;
            this.ndefText = ndefText;
            this.hceAid = hceAid;
        }

        public JSONObject toJson() throws Exception {
            return new JSONObject()
                .put("id", id)
                .put("name", name)
                .put("uid", uidHex)
                .put("atqa", atqaHex)
                .put("sak", sakHex)
                .put("tech", techSummary)
                .put("sector0", sector0Hex)
                .put("ndef", ndefText)
                .put("aid", hceAid);
        }

        public static CardProfile fromJson(JSONObject o) {
            return new CardProfile(
                o.optString("id", ""),
                o.optString("name", "门禁卡"),
                o.optString("uid", ""),
                o.optString("atqa", "0400"),
                o.optString("sak", "08"),
                o.optString("tech", "NfcA"),
                o.optString("sector0", ""),
                o.optString("ndef", ""),
                o.optString("aid", "")
            );
        }

        public String formattedUid() {
            if (uidHex == null || uidHex.length() < 2) return "";
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i + 1 < uidHex.length(); i += 2) {
                if (i > 0) sb.append(':');
                sb.append(uidHex, i, i + 2);
            }
            return sb.toString();
        }
    }

    public static List<CardProfile> loadAll(Context ctx) {
        List<CardProfile> list = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(Prefs.getNfcCardsJson(ctx));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) {
                    CardProfile cp = CardProfile.fromJson(o);
                    if (!cp.uidHex.isEmpty()) list.add(cp);
                }
            }
        } catch (Exception ignored) {}
        return list;
    }

    public static void saveAll(Context ctx, List<CardProfile> list) {
        JSONArray arr = new JSONArray();
        for (CardProfile cp : list) {
            try {
                arr.put(cp.toJson());
            } catch (Exception ignored) {}
        }
        Prefs.setNfcCardsJson(ctx, arr.toString());
    }

    public static CardProfile getActiveCard(Context ctx) {
        String activeId = Prefs.getActiveNfcCardId(ctx);
        if (activeId == null || activeId.isEmpty()) return null;
        for (CardProfile cp : loadAll(ctx)) {
            if (activeId.equals(cp.id)) return cp;
        }
        return null;
    }

    public static CardProfile findByUid(Context ctx, String uidHex) {
        if (uidHex == null || uidHex.isEmpty()) return null;
        for (CardProfile cp : loadAll(ctx)) {
            if (uidHex.equalsIgnoreCase(cp.uidHex)) return cp;
        }
        return null;
    }

    public static CardProfile readTag(Tag tag) {
        if (tag == null) return null;
        byte[] uid = tag.getId();
        String uidHex = bytesToHex(uid);
        if (uidHex.isEmpty()) return null;

        String atqaHex = "0400";
        String sakHex = "08";
        NfcA nfcA = NfcA.get(tag);
        if (nfcA != null) {
            byte[] atqa = nfcA.getAtqa();
            if (atqa != null && atqa.length == 2) {
                atqaHex = bytesToHex(atqa);
            }
            sakHex = String.format(Locale.US, "%02X", nfcA.getSak() & 0xFF);
        }

        StringBuilder techSb = new StringBuilder();
        for (String t : tag.getTechList()) {
            int dot = t.lastIndexOf('.');
            String shortName = (dot >= 0) ? t.substring(dot + 1) : t;
            if (techSb.length() > 0) techSb.append(", ");
            techSb.append(shortName);
        }

        String sector0Hex = "";
        MifareClassic mfc = MifareClassic.get(tag);
        if (mfc != null) {
            try {
                mfc.connect();
                boolean authed = false;
                for (byte[] key : DEFAULT_MIFARE_KEYS) {
                    if (mfc.authenticateSectorWithKeyA(0, key)) {
                        authed = true;
                        break;
                    }
                }
                if (authed) {
                    byte[] b0 = mfc.readBlock(0);
                    sector0Hex = bytesToHex(b0);
                }
            } catch (Exception ignored) {
            } finally {
                try { mfc.close(); } catch (Exception ignored) {}
            }
        } else {
            MifareUltralight mfu = MifareUltralight.get(tag);
            if (mfu != null) {
                try {
                    mfu.connect();
                    byte[] pages = mfu.readPages(0);
                    sector0Hex = bytesToHex(pages);
                } catch (Exception ignored) {
                } finally {
                    try { mfu.close(); } catch (Exception ignored) {}
                }
            }
        }

        String ndefText = "";
        Ndef ndef = Ndef.get(tag);
        if (ndef != null) {
            try {
                ndef.connect();
                NdefMessage msg = ndef.getNdefMessage();
                if (msg == null) msg = ndef.getCachedNdefMessage();
                if (msg != null && msg.getRecords().length > 0) {
                    ndefText = extractReadableNdef(msg.getRecords()[0]);
                }
            } catch (Exception ignored) {
            } finally {
                try { ndef.close(); } catch (Exception ignored) {}
            }
        }

        String hceAid = "";
        IsoDep iso = IsoDep.get(tag);
        if (iso != null) {
            hceAid = "F04A454C4C59444F4F52";
        }

        String id = "card_" + System.currentTimeMillis();
        String defaultName = "门禁卡 " + uidHex.substring(0, Math.min(4, uidHex.length()));
        return new CardProfile(id, defaultName, uidHex, atqaHex, sakHex,
            techSb.toString(), sector0Hex, ndefText, hceAid);
    }

    /**
     * Writes a saved 4-byte UID onto a blank writable MIFARE Classic CUID/FUID Gen2 card (Block 0)
     * after checking default keys and computing the exact BCC XOR checksum byte.
     */
    public static String writeUidToCuidCard(Tag tag, CardProfile profile) {
        if (tag == null || profile == null) return "未检测到卡片";
        byte[] uid = hexToBytes(profile.uidHex);
        if (uid == null || uid.length != 4) {
            return "CUID Block 0 仅支持写入 4 字节 UID（当前为 " + (uid == null ? 0 : uid.length) + " 字节）";
        }
        byte[] atqa = hexToBytes(profile.atqaHex);
        if (atqa == null || atqa.length != 2) atqa = new byte[]{0x04, 0x00};
        byte[] sakArr = hexToBytes(profile.sakHex);
        byte sak = (sakArr != null && sakArr.length == 1) ? sakArr[0] : 0x08;

        MifareClassic mfc = MifareClassic.get(tag);
        if (mfc == null) {
            return "该卡片不是 MIFARE Classic CUID/FUID 可写卡";
        }
        try {
            mfc.connect();
            boolean authed = false;
            for (byte[] key : DEFAULT_MIFARE_KEYS) {
                if (mfc.authenticateSectorWithKeyA(0, key) || mfc.authenticateSectorWithKeyB(0, key)) {
                    authed = true;
                    break;
                }
            }
            if (!authed) {
                return "扇区 0 认证失败（非默认密钥空白卡或已锁死）";
            }
            byte[] block0 = new byte[16];
            byte[] origB0 = hexToBytes(profile.sector0Hex);
            if (origB0 != null && origB0.length == 16) {
                System.arraycopy(origB0, 0, block0, 0, 16);
            } else {
                Arrays.fill(block0, (byte) 0);
                block0[7] = (byte) 0x62;
                block0[8] = (byte) 0x63;
                block0[9] = (byte) 0x64;
                block0[10] = (byte) 0x65;
            }
            System.arraycopy(uid, 0, block0, 0, 4);
            block0[4] = (byte) (uid[0] ^ uid[1] ^ uid[2] ^ uid[3]); // Mandatory BCC checksum
            block0[5] = sak;
            block0[6] = atqa[0];
            block0[7] = atqa[1];
            mfc.writeBlock(0, block0);
            return "OK";
        } catch (Exception e) {
            return "写入失败（普通非 CUID 卡片 Block 0 只读）: " + e.getMessage();
        } finally {
            try { mfc.close(); } catch (Exception ignored) {}
        }
    }

    public static String writeNdefToTag(Tag tag, String textOrUri) {
        if (tag == null || textOrUri == null || textOrUri.trim().isEmpty()) {
            return "请输入有效文本或 URI";
        }
        String val = textOrUri.trim();
        NdefRecord rec = val.contains("://")
            ? NdefRecord.createUri(val)
            : NdefRecord.createTextRecord("zh", val);
        NdefMessage msg = new NdefMessage(new NdefRecord[]{rec});
        Ndef ndef = Ndef.get(tag);
        if (ndef == null) {
            return "该标签不支持 NDEF 格式";
        }
        try {
            ndef.connect();
            if (!ndef.isWritable()) return "该 NDEF 标签为只读";
            int sz = msg.toByteArray().length;
            if (sz > ndef.getMaxSize()) return "标签容量不足 (" + sz + " > " + ndef.getMaxSize() + " B)";
            ndef.writeNdefMessage(msg);
            return "OK";
        } catch (Exception e) {
            return "NDEF 写入失败: " + e.getMessage();
        } finally {
            try { ndef.close(); } catch (Exception ignored) {}
        }
    }

    private static String extractReadableNdef(NdefRecord rec) {
        if (rec == null) return "";
        try {
            if (rec.toUri() != null) return rec.toUri().toString();
            byte[] payload = rec.getPayload();
            if (payload != null && payload.length > 1 && rec.getTnf() == NdefRecord.TNF_WELL_KNOWN
                    && Arrays.equals(rec.getType(), NdefRecord.RTD_TEXT)) {
                int langLen = payload[0] & 0x3F;
                if (1 + langLen < payload.length) {
                    return new String(payload, 1 + langLen, payload.length - 1 - langLen, StandardCharsets.UTF_8);
                }
            }
        } catch (Exception ignored) {}
        return "";
    }

    public static String bytesToHex(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return "";
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format(Locale.US, "%02X", b & 0xFF));
        }
        return sb.toString();
    }

    public static byte[] hexToBytes(String hex) {
        if (hex == null) return null;
        String clean = hex.replaceAll("[:\\s-]", "").trim();
        if (clean.isEmpty() || (clean.length() & 1) != 0) return null;
        byte[] out = new byte[clean.length() / 2];
        for (int i = 0; i < out.length; i++) {
            int hi = Character.digit(clean.charAt(i * 2), 16);
            int lo = Character.digit(clean.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) return null;
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }
}
