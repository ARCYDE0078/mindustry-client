import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.security.*;
import java.security.spec.*;
import java.util.*;
import java.util.zip.*;

/**
 * Подписывает ассет релиза, чтобы апдейтер клиента (mindustry.net.UpdateVerifier) его принял. Порт {@code SignRelease}
 * из клиента GL; формат подписи тот же, но с заголовком MONOLITH-UPDATE-1. Запускается обычным JDK 17+, сборка не нужна:
 *
 *   java release/SignRelease.java keygen &lt;файл ключа&gt;                 - делает пару ключей, печатает ПУБЛИЧНЫЙ ключ
 *   java release/SignRelease.java sign &lt;файл ключа&gt; desktop &lt;файл&gt;   - пишет &lt;файл&gt;.sig рядом с файлом
 *
 * Как включить подписи (один раз, делает sonka, ключ НЕ придумывается и НЕ коммитится):
 *   1. java release/SignRelease.java keygen ~/секреты/monolith-release.key   (файл вне репозитория, сделать копию!)
 *   2. печатанный публичный ключ вписать в UpdateVerifier.publicKey и закоммитить;
 *   3. всё содержимое файла ключа (две строки private=..., public=...) положить в секрет репозитория UPDATE_SIGNING_KEY
 *      (GitHub: Settings - Secrets and variables - Actions) - release-custom.yml подпишет каждый релиз сам.
 * Без закрытого ключа ни один клиент уже не примет обновление: потеряешь ключ - придётся выпускать сборку с новым.
 *
 * В релиз подпись уходит ассетом update.sig (имя БЕЗ слов desktop/mindustry: старые клиенты выбирают jar по ним).
 */
public class SignRelease{
    static final String header = "MONOLITH-UPDATE-1";

    public static void main(String[] args) throws Exception{
        if(args.length >= 2 && args[0].equals("keygen")){
            keygen(Paths.get(args[1]));
        }else if(args.length >= 4 && args[0].equals("sign")){
            sign(Paths.get(args[1]), args[2], Paths.get(args[3]));
        }else{
            System.err.println("usage: keygen <key file> | sign <key file> desktop <file>");
            System.exit(1);
        }
    }

    static void keygen(Path keyFile) throws Exception{
        if(Files.exists(keyFile)) throw new IOException(keyFile + " already exists, refusing to overwrite a release key");
        KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        Base64.Encoder b64 = Base64.getEncoder();
        String text = "private=" + b64.encodeToString(pair.getPrivate().getEncoded()) + "\n"
            + "public=" + b64.encodeToString(pair.getPublic().getEncoded()) + "\n";
        Files.writeString(keyFile, text, StandardCharsets.UTF_8);
        try{
            Files.setPosixFilePermissions(keyFile, PosixFilePermissions.fromString("rw-------")); // закрытый ключ - только владельцу
        }catch(UnsupportedOperationException ignored){} // не POSIX (Windows) - остаются права каталога
        System.out.println("public key (raw, put into UpdateVerifier.publicKey): " + b64.encodeToString(rawPublic(pair.getPublic())));
        System.err.println("private key written to " + keyFile + " - keep it OUTSIDE the repository and back it up");
    }

    static byte[] rawPublic(PublicKey key){
        byte[] x509 = key.getEncoded();
        return Arrays.copyOfRange(x509, x509.length - 32, x509.length);
    }

    static void sign(Path keyFile, String kind, Path file) throws Exception{
        if(!kind.equals("desktop")) throw new IllegalArgumentException("unknown kind " + kind + " (only desktop is published)");

        Properties key = new Properties();
        try(Reader r = Files.newBufferedReader(keyFile, StandardCharsets.UTF_8)){ key.load(r); }
        KeyFactory factory = KeyFactory.getInstance("Ed25519");
        PrivateKey priv = factory.generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(key.getProperty("private").trim())));
        PublicKey pub = factory.generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(key.getProperty("public").trim())));

        long buildTime = buildTime(file);
        if(buildTime <= 0) throw new IOException("no buildTime in version.properties of " + file + " (build it with the current build.gradle)");

        String body = header + "\n"
            + "kind=" + kind + "\n"
            + "buildTime=" + buildTime + "\n"
            + "size=" + Files.size(file) + "\n"
            + "sha256=" + sha256(file) + "\n";

        Signature signer = Signature.getInstance("Ed25519");
        signer.initSign(priv);
        signer.update(body.getBytes(StandardCharsets.UTF_8));
        byte[] sig = signer.sign();

        // сверка парой: ключ из файла мог быть собран из двух разных пар
        Signature check = Signature.getInstance("Ed25519");
        check.initVerify(pub);
        check.update(body.getBytes(StandardCharsets.UTF_8));
        if(!check.verify(sig)) throw new IllegalStateException("private and public key in " + keyFile + " do not match");

        String sigText = body + "sig=" + Base64.getEncoder().encodeToString(sig) + "\n";
        Path out = file.resolveSibling(file.getFileName() + ".sig");
        Files.writeString(out, sigText, StandardCharsets.UTF_8);
        System.err.println("signed " + kind + " build " + buildTime + " -> " + out);
    }

    /** version.properties лежит в корне jar. */
    static long buildTime(Path file) throws IOException{
        try(ZipFile zip = new ZipFile(file.toFile())){
            ZipEntry entry = zip.getEntry("version.properties");
            if(entry == null) return 0;
            Properties props = new Properties();
            try(InputStream in = zip.getInputStream(entry)){ props.load(in); }
            return Long.parseLong(props.getProperty("buildTime", "0").trim());
        }
    }

    static String sha256(Path file) throws Exception{
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try(InputStream in = Files.newInputStream(file)){
            byte[] buf = new byte[1 << 16];
            int n;
            while((n = in.read(buf)) > 0) digest.update(buf, 0, n);
        }
        return HexFormat.of().formatHex(digest.digest());
    }
}
