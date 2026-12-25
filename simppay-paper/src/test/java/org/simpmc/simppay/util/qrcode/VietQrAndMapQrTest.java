package org.simpmc.simppay.util.qrcode;

import org.junit.jupiter.api.Test;
import org.simpmc.simppay.util.qrcode.vietqr.VietQr;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class VietQrAndMapQrTest {

    @Test
    void vietQrGeneratesValidEmvCoPayloadAndCrc16Checksum() {
        String qr = VietQr.getVietQr("970422", "0123456789", "50000", "payos");
        assertNotNull(qr);
        assertTrue(qr.startsWith("000201010212"));
        assertTrue(qr.contains("970422"));
        assertTrue(qr.contains("0123456789"));
        assertTrue(qr.contains("53037045405500005802VN"));
        assertTrue(qr.contains("0805payos"));
        assertTrue(qr.length() > 16);

        // Verify trailing 4-char uppercase hex CRC-16/CCITT-FALSE
        String bodyWithoutCrc = qr.substring(0, qr.length() - 4);
        String actualCrc = qr.substring(qr.length() - 4);
        String expectedCrc = String.format("%04X", VietQr.crc16(bodyWithoutCrc.getBytes(StandardCharsets.UTF_8)));
        assertEquals(expectedCrc, actualCrc);

        // Empty amount falls back to static QR without amount tag
        String staticQr = VietQr.getVietQr("970422", "0123456789", "", "payos");
        assertTrue(staticQr.startsWith("000201010212"));
        assertFalse(staticQr.contains("5303704"));

        // Invalid inputs return empty string rather than throwing
        assertEquals("", VietQr.getVietQr(null, "0123456789", "50000", "payos"));
        assertEquals("", VietQr.getVietQr("123", "0123456789", "50000", "payos"));
        assertEquals("", VietQr.getVietQr("970422", "", "50000", "payos"));
    }

    @Test
    void mapQrEncodesVietQrInto128x128MapWithDistinctModules() {
        assertNull(MapQR.encodeTextToMapBytes(null));
        assertNull(MapQR.encodeTextToMapBytes(""));

        String qr = VietQr.getVietQr("970422", "0123456789", "100000", "payos");
        byte[] mapBytes = MapQR.encodeTextToMapBytes(qr);
        assertNotNull(mapBytes);
        assertEquals(128 * 128, mapBytes.length);

        // Border corner (0,0) is white; interior must contain at least one black pixel differing from corner
        byte borderPixel = mapBytes[0];
        boolean hasContrast = false;
        for (byte b : mapBytes) {
            if (b != borderPixel) {
                hasContrast = true;
                break;
            }
        }
        assertTrue(hasContrast, "Encoded QR map must contain both dark and light modules");
    }
}
