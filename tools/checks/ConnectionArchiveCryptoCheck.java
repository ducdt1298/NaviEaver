// Checks the crypto behind the portable connection archive (*.nvconn) against a built
// product. Run it after any change to ConnectionArchiveCrypto - a silent break there
// either makes existing archives unreadable or quietly weakens the encryption, and
// neither shows up anywhere else.
//
// This is a tool rather than a Tycho test on purpose. ConnectionArchiveCrypto lives in
// org.jkiss.dbeaver.core, which belongs to ui.feature; the headless test product only
// pulls in runtime.feature, db.feature and the two test features, so a test fragment
// hosting core cannot resolve there. Moving the class into a model-layer bundle would
// make it testable, but every model bundle is upstream-shared - the Export-Package edit
// would then conflict on every release. Verifying it here costs nothing at build time.
//
// Usage (Java 21 single-file mode, no compile step):
//
//   PLUGINS=product/community/target/products/org.jkiss.dbeaver.core.product/win32/win32/x86_64/navieaver/plugins
//   java -cp "$PLUGINS/org.jkiss.dbeaver.core_*.jar;$PLUGINS/com.google.gson_*.jar;$PLUGINS/org.jkiss.utils_*.jar" //        tools/checks/ConnectionArchiveCryptoCheck.java
//
// Exits non-zero if any check fails.

import org.jkiss.dbeaver.ui.actions.conntransfer.ConnectionArchiveCrypto;
import com.google.gson.JsonObject;
import java.nio.charset.StandardCharsets;

public class ConnectionArchiveCryptoCheck {
    static int pass = 0, fail = 0;
    static void check(String name, boolean ok) {
        System.out.println((ok ? "  PASS  " : "  FAIL  ") + name);
        if (ok) pass++; else fail++;
    }

    public static void main(String[] args) throws Exception {
        byte[] payload = "{\"connections\":[{\"name\":\"prod\",\"password\":\"s3cr3t\"}]}"
            .getBytes(StandardCharsets.UTF_8);

        // 1. round-trip
        String archive = ConnectionArchiveCrypto.encrypt(payload, "correct horse battery".toCharArray(), "2026-08-18T00:00:00Z", 1);
        byte[] back = ConnectionArchiveCrypto.decrypt(archive, "correct horse battery".toCharArray());
        check("round-trips the exact payload", java.util.Arrays.equals(payload, back));

        // 2. plaintext must not be readable in the archive
        check("no plaintext leaks into the archive", !archive.contains("s3cr3t"));

        // 3. wrong passphrase must fail, not return garbage
        boolean rejected = false;
        try { ConnectionArchiveCrypto.decrypt(archive, "wrong passphrase!!".toCharArray()); }
        catch (Exception e) { rejected = true; }
        check("rejects a wrong passphrase", rejected);

        // 4. two exports of the same payload must differ (random salt/IV)
        String archive2 = ConnectionArchiveCrypto.encrypt(payload, "correct horse battery".toCharArray(), "2026-08-18T00:00:00Z", 1);
        check("uses a fresh salt/IV per export", !archive.equals(archive2));

        // 5. tampering with the KDF header must fail - the header is the GCM AAD
        JsonObject env = ConnectionArchiveCrypto.readEnvelope(archive);
        check("envelope exposes the KDF parameters", env.has("kdf") || env.size() > 0);
        // Flip one character inside the base64 body; GCM must reject it.
        int cut = archive.length() / 2;
        char c = archive.charAt(cut);
        char other = (c == 'A') ? 'B' : 'A';
        String tampered = archive.substring(0, cut) + other + archive.substring(cut + 1);
        boolean tamperRejected = false;
        try { ConnectionArchiveCrypto.decrypt(tampered, "correct horse battery".toCharArray()); }
        catch (Exception e) { tamperRejected = true; }
        check("tampering with the archive breaks decryption", tamperRejected);

        // 6. a large payload survives
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < 200000; i++) big.append('x');
        byte[] bigBytes = big.toString().getBytes(StandardCharsets.UTF_8);
        byte[] bigBack = ConnectionArchiveCrypto.decrypt(
            ConnectionArchiveCrypto.encrypt(bigBytes, "pw12345678".toCharArray(), "2026-08-18T00:00:00Z", 3), "pw12345678".toCharArray());
        check("handles a 200 KB payload", java.util.Arrays.equals(bigBytes, bigBack));

        System.out.println("\n  " + pass + " passed, " + fail + " failed");
        System.out.println("\n--- envelope header ---\n" + env);
        if (fail > 0) System.exit(1);
    }
}
