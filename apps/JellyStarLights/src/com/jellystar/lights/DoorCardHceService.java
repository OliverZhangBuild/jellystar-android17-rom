package com.jellystar.lights;

import android.nfc.cardemulation.HostApduService;
import android.os.Bundle;

import java.nio.charset.StandardCharsets;

/**
 * Standard Android HostApduService (category="other") for ISO-DEP / Type-4 door-access AIDs.
 * Never registers payment AIDs so Alipay Tap-to-Pay and UnionPay QuickPass are unaffected.
 */
public class DoorCardHceService extends HostApduService {
    private static final byte[] SW_OK = new byte[]{(byte) 0x90, 0x00};
    private static final byte[] SW_NOT_FOUND = new byte[]{0x6A, (byte) 0x82};

    @Override
    public byte[] processCommandApdu(byte[] commandApdu, Bundle extras) {
        if (commandApdu == null || commandApdu.length < 4) {
            return SW_NOT_FOUND;
        }
        // Respond to ISO 7816-4 SELECT AID (00 A4 04 00 ...) with active card UID + 9000
        if (commandApdu[0] == 0x00 && commandApdu[1] == (byte) 0xA4 && commandApdu[2] == 0x04) {
            NfcCardStore.CardProfile active = NfcCardStore.getActiveCard(this);
            if (active != null && active.uidHex != null && !active.uidHex.isEmpty()) {
                byte[] uidBytes = NfcCardStore.hexToBytes(active.uidHex);
                if (uidBytes != null && uidBytes.length > 0) {
                    byte[] resp = new byte[uidBytes.length + 2];
                    System.arraycopy(uidBytes, 0, resp, 0, uidBytes.length);
                    resp[uidBytes.length] = (byte) 0x90;
                    resp[uidBytes.length + 1] = 0x00;
                    return resp;
                }
            }
            byte[] tag = "JELLYSTAR".getBytes(StandardCharsets.US_ASCII);
            byte[] resp = new byte[tag.length + 2];
            System.arraycopy(tag, 0, resp, 0, tag.length);
            resp[tag.length] = (byte) 0x90;
            resp[tag.length + 1] = 0x00;
            return resp;
        }
        return SW_OK;
    }

    @Override
    public void onDeactivated(int reason) {
    }
}
