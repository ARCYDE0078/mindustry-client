package mindustry.net;

import arc.files.*;
import mindustry.core.*;

import java.io.*;
import java.nio.charset.*;
import java.security.*;
import java.security.spec.*;
import java.util.*;

/**
 * Проверяет, что скачанное обновление подписано ключом релизов (скрипт {@code release/SignRelease.java}), прежде чем
 * запускать его как отдельный процесс. Порт {@code UpdateVerifier} из клиента GL: подпись покрывает вид сборки, время
 * её сборки, размер и SHA-256, так что релиз нельзя ни подменить другим файлом, ни откатить на старую подписанную сборку.
 * <p>
 * Зачем сверх SHA-256 ({@link BeControl}): сумма лежит в том же релизе, что и jar, так что тот, кто сумел подменить
 * ассет, подменит и её. Подпись без закрытого ключа подделать нельзя, а ключ живёт только в секрете репозитория.
 * <p>
 * Отличия {@code sonka:} (1) проверка на стандартной JCA {@code Signature("Ed25519")} (Java 15+, у нас 17), а не на
 * Bouncy Castle: апдейтер только десктопный, лишняя зависимость не нужна; (2) пока {@link #publicKey} пуст, подписи
 * НЕ требуются (остаётся SHA-256) - ключ создаёт и вписывает сам sonka, придумывать его нельзя; (3) вид сборки один -
 * {@code desktop}, других ассетов в релизе нет; (4) формат помечен {@code MONOLITH-UPDATE-1}, чтобы подпись GL-Client
 * (другой ключ, но тот же формат) даже случайно не сошла за свою.
 */
public class UpdateVerifier{
    /**
     * Публичный Ed25519-ключ релизов, 32 байта в base64 (печатает {@code java release/SignRelease.java keygen <файл>}).
     * ПУСТО = подписи не включены: клиент ставит обновление по SHA-256, как раньше. Стоит вписать ключ - и клиенты
     * этой сборки и новее принимают ТОЛЬКО подписанные релизы (workflow тогда обязан подписывать, см. release-custom.yml).
     */
    static final String publicKey = "";
    static final String header = "MONOLITH-UPDATE-1";
    /** Единственный вид сборки, который публикуем и принимаем. */
    public static final String kind = "desktop";
    /** Самый большой принимаемый файл подписи; настоящий - пара сотен байт. */
    public static final int maxSigSize = 4096;
    /** Префикс X.509 SubjectPublicKeyInfo для Ed25519: JCA не принимает голые 32 байта ключа. */
    private static final byte[] x509Prefix = {0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00};

    /** @return включены ли подписи (вписан ли публичный ключ релизов). */
    public static boolean configured(){
        return !publicKey.isEmpty();
    }

    /** Бросает исключение с понятной причиной, если файл не совпадает с подписью. Вызывать только при {@link #configured()}. */
    public static void verify(Fi file, String sigText) throws IOException{
        if(!configured()) throw new IOException("no release key is configured");
        verify(file, sigText, kind, publicKey, Version.buildTime);
    }

    /** Ядро проверки с явным ключом и временем запущенной сборки (для тестов и для настоящего вызова выше). */
    static void verify(Fi file, String sigText, String expectedKind, String rawPublicKeyBase64, long runningBuildTime) throws IOException{
        String[] lines = sigText.replace("\r", "").split("\n");
        StringBuilder body = new StringBuilder();
        String sig = null, sigKind = null, sha = null;
        long buildTime = -1, size = -1;

        if(lines.length == 0 || !lines[0].equals(header)) throw new IOException("unknown signature format");
        for(String line : lines){
            if(line.startsWith("sig=")){
                sig = line.substring(4).trim();
                break;
            }
            body.append(line).append('\n');
            if(line.startsWith("kind=")) sigKind = line.substring(5).trim();
            else if(line.startsWith("buildTime=")) buildTime = parseLong(line.substring(10).trim(), -1);
            else if(line.startsWith("size=")) size = parseLong(line.substring(5).trim(), -1);
            else if(line.startsWith("sha256=")) sha = line.substring(7).trim().toLowerCase();
        }
        if(sig == null || sigKind == null || sha == null || buildTime <= 0 || size < 0) throw new IOException("incomplete signature");

        byte[] sigBytes;
        byte[] rawKey;
        try{
            sigBytes = Base64.getDecoder().decode(sig);
            rawKey = Base64.getDecoder().decode(rawPublicKeyBase64);
        }catch(IllegalArgumentException e){
            throw new IOException("bad signature or key encoding");
        }
        if(rawKey.length != 32) throw new IOException("the release key must be 32 bytes, got " + rawKey.length);

        try{
            byte[] x509 = Arrays.copyOf(x509Prefix, x509Prefix.length + 32);
            System.arraycopy(rawKey, 0, x509, x509Prefix.length, 32);
            PublicKey key = KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(x509));
            Signature verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(key);
            verifier.update(body.toString().getBytes(StandardCharsets.UTF_8));
            if(!verifier.verify(sigBytes)) throw new IOException("signature does not match the release key");
        }catch(GeneralSecurityException e){
            // SignatureException тоже сюда: битая подпись (не 64 байта) - то же, что неверная
            throw new IOException("signature check failed: " + e.getMessage(), e);
        }

        if(!sigKind.equals(expectedKind)) throw new IOException("build is signed for " + sigKind + ", this game needs " + expectedKind);
        if(runningBuildTime > 0 && buildTime <= runningBuildTime) throw new IOException("signed build is not newer than the running one");
        if(file.length() != size) throw new IOException("file size differs from the signed one");
        if(!sha256(file).equals(sha)) throw new IOException("file hash differs from the signed one");
    }

    private static long parseLong(String s, long def){
        try{
            return Long.parseLong(s);
        }catch(NumberFormatException e){
            return def;
        }
    }

    static String sha256(Fi file) throws IOException{
        try(InputStream in = file.read()){
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[1 << 16];
            int n;
            while((n = in.read(buf)) > 0) digest.update(buf, 0, n);
            StringBuilder out = new StringBuilder();
            for(byte b : digest.digest()) out.append(String.format("%02x", b & 0xff));
            return out.toString();
        }catch(NoSuchAlgorithmException e){
            throw new IOException(e);
        }
    }
}
