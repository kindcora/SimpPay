package org.simpmc.simppay.util;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HashUtilsTest {

    @Test
    void hmacSha256HexMatchesStandardTestVector() throws Exception {
        // RFC 4231 Test Case 2: key="Jefe", data="what do ya want for nothing?"
        String expected = "5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843";
        assertEquals(expected, HashUtils.hmacSha256Hex("Jefe", "what do ya want for nothing?"));
    }

    @Test
    void isValidDataVerifiesAndRejectsTamperedPayloads() throws Exception {
        String checksumKey = "test-checksum-secret-key";
        JsonObject data = new JsonObject();
        data.addProperty("orderCode", 123456L);
        data.addProperty("amount", 50000);
        data.addProperty("description", "payos");
        data.add("nullableField", JsonNull.INSTANCE);

        // Keys sorted alphabetically: amount, description, nullableField, orderCode
        String canonical = "amount=50000&description=payos&nullableField=&orderCode=123456";
        String validSig = HashUtils.hmacSha256Hex(checksumKey, canonical);

        assertTrue(HashUtils.isValidData(data, validSig, checksumKey));
        assertTrue(HashUtils.isValidData(data, validSig.toUpperCase(), checksumKey));

        // Tampered amount must fail verification
        data.addProperty("amount", 500000);
        assertFalse(HashUtils.isValidData(data, validSig, checksumKey));

        // Wrong secret key must fail
        data.addProperty("amount", 50000);
        assertFalse(HashUtils.isValidData(data, validSig, "wrong-key"));

        // Null inputs must return false cleanly
        assertFalse(HashUtils.isValidData(null, validSig, checksumKey));
        assertFalse(HashUtils.isValidData(data, null, checksumKey));
        assertFalse(HashUtils.isValidData(data, validSig, null));
    }

    @Test
    void md5AndRandomUtilitiesWorkWithinBounds() {
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", HashUtils.md5Hash(""));
        assertEquals("900150983cd24fb0d6963f7d28e17f72", HashUtils.md5Hash("abc"));

        for (int i = 0; i < 100; i++) {
            double d = HashUtils.randomDouble("1.5", "3.5");
            assertTrue(d >= 1.5 && d < 3.5, "Expected [1.5, 3.5), got " + d);

            int n = HashUtils.randomInt("5", "10");
            assertTrue(n >= 5 && n <= 10, "Expected [5, 10], got " + n);
        }
    }
}
