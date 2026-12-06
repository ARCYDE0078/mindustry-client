package mindustry.net;

import arc.files.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.*;

import java.io.*;
import java.nio.charset.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Подпись релиза ({@link UpdateVerifier}) в связке с настоящим скриптом {@code release/SignRelease.java}: ключи и подпись
 * делает он (отдельным процессом JDK), проверяет клиентский код. Так сверяются оба конца формата, а не только наш
 * разбор собственного тестового текста. Ключи тестовые, одноразовые, во временном каталоге - в репозиторий не попадают.
 */
public class UpdateVerifierTest{
    static final long signedTime = 1_800_000_000_000L;

    @TempDir
    Path dir;
    Path script;
    String pub;       // публичный ключ (сырой, base64) пары № 1
    Path keyFile;

    @BeforeEach
    void setup() throws Exception{
        script = findScript();
        assumeTrue(script != null, "release/SignRelease.java не найден (тест запущен вне репозитория)");
        keyFile = dir.resolve("a.key");
        pub = keygen(keyFile);
    }

    static Path findScript(){
        Path p = Paths.get("").toAbsolutePath();
        while(p != null){
            Path s = p.resolve("release").resolve("SignRelease.java");
            if(Files.exists(s)) return s;
            p = p.getParent();
        }
        return null;
    }

    /** Запуск SignRelease отдельным JDK; возвращает stdout (для keygen - публичный ключ после двоеточия). */
    String run(String... args) throws Exception{
        List<String> cmd = new ArrayList<>();
        cmd.add(Paths.get(System.getProperty("java.home"), "bin", "java").toString());
        cmd.add(script.toString());
        cmd.addAll(Arrays.asList(args));
        Process proc = new ProcessBuilder(cmd).redirectErrorStream(false).start();
        String out = new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        String err = new String(proc.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, proc.waitFor(), "SignRelease упал: " + err);
        return out.trim();
    }

    String keygen(Path file) throws Exception{
        String out = run("keygen", file.toString());
        return out.substring(out.lastIndexOf(": ") + 2).trim();
    }

    /** jar с version.properties (buildTime) и ещё одним файлом - ровно то, что читает SignRelease. */
    Path jar(String name, long buildTime, String payload) throws Exception{
        Path jar = dir.resolve(name);
        try(ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jar))){
            zip.putNextEntry(new ZipEntry("version.properties"));
            zip.write(("buildTime=" + buildTime + "\n").getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("payload.txt"));
            zip.write(payload.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return jar;
    }

    /** Подписывает jar ключом № 1 и возвращает текст .sig. */
    String signed(Path jar) throws Exception{
        run("sign", keyFile.toString(), "desktop", jar.toString());
        return Files.readString(jar.resolveSibling(jar.getFileName() + ".sig"), StandardCharsets.UTF_8);
    }

    static void verify(Path jar, String sig, String pubKey, long running) throws IOException{
        UpdateVerifier.verify(new Fi(jar.toFile()), sig, "desktop", pubKey, running);
    }

    static String message(Path jar, String sig, String pubKey, long running){
        IOException e = assertThrows(IOException.class, () -> verify(jar, sig, pubKey, running));
        return e.getMessage();
    }

    @Test
    void signedBuildIsAccepted() throws Exception{
        Path jar = jar("ok.jar", signedTime, "release payload");
        String sig = signed(jar);

        assertTrue(sig.startsWith("MONOLITH-UPDATE-1\n"));
        assertDoesNotThrow(() -> verify(jar, sig, pub, signedTime - 1000));
        assertDoesNotThrow(() -> verify(jar, sig, pub, 0), "неизвестное время запущенной сборки (0) откат не проверяет");
    }

    @Test
    void swappedFileIsRejected() throws Exception{
        Path jar = jar("a.jar", signedTime, "release payload");
        String sig = signed(jar);

        // подменили jar после подписания: другое содержимое той же длины (сверка по размеру ещё проходит, по хэшу - нет)
        Path fake = jar("fake.jar", signedTime, "RELEASE PAYLOAD");
        assertEquals(Files.size(jar), Files.size(fake));
        assertTrue(message(fake, sig, pub, 0).contains("hash differs"));

        // другой размер
        Path longer = jar("longer.jar", signedTime, "release payload and some more");
        assertTrue(message(longer, sig, pub, 0).contains("size differs"));
    }

    @Test
    void signatureByAnotherKeyIsRejected() throws Exception{
        Path other = dir.resolve("b.key");
        String otherPub = keygen(other);
        Path jar = jar("a.jar", signedTime, "release payload");
        String sig = signed(jar); // подписано ключом № 1

        assertTrue(message(jar, sig, otherPub, 0).contains("does not match"), "подпись чужим ключом не принимается");
    }

    @Test
    void tamperedSignedFieldsAreRejected() throws Exception{
        Path jar = jar("a.jar", signedTime, "release payload");
        String sig = signed(jar);

        // каждое поле тела подписано: правка любого ломает подпись
        String newerTime = sig.replaceAll("buildTime=\\d+", "buildTime=" + (signedTime + 999_999));
        assertTrue(message(jar, newerTime, pub, 0).contains("does not match"));
        String otherSize = sig.replaceAll("size=\\d+", "size=1");
        assertTrue(message(jar, otherSize, pub, 0).contains("does not match"));
        String otherKind = sig.replace("kind=desktop", "kind=android");
        assertTrue(message(jar, otherKind, pub, 0).contains("does not match"));
    }

    @Test
    void rollbackToAnOlderSignedBuildIsRejected() throws Exception{
        Path jar = jar("old.jar", signedTime, "old release");
        String sig = signed(jar);

        assertTrue(message(jar, sig, pub, signedTime).contains("not newer"), "та же сборка");
        assertTrue(message(jar, sig, pub, signedTime + 1).contains("not newer"), "запущена более новая - откат");
    }

    @Test
    void buildSignedForAnotherKindIsRejected() throws Exception{
        Path jar = jar("a.jar", signedTime, "release payload");
        String sig = signed(jar);

        IOException e = assertThrows(IOException.class, () -> UpdateVerifier.verify(new Fi(jar.toFile()), sig, "android", pub, 0));
        assertTrue(e.getMessage().contains("signed for desktop"));
    }

    @Test
    void garbageIsRejectedWithoutCrashing() throws Exception{
        Path jar = jar("a.jar", signedTime, "release payload");
        String sig = signed(jar);

        assertEquals("unknown signature format", message(jar, "", pub, 0));
        assertEquals("unknown signature format", message(jar, "GL-UPDATE-1\nkind=desktop\n", pub, 0), "формат другого клиента не наш");
        assertEquals("incomplete signature", message(jar, "MONOLITH-UPDATE-1\nkind=desktop\n", pub, 0));
        // обрезанная подпись: не 64 байта - SignatureException внутри JCA, наружу только IOException
        String cut = sig.replaceAll("sig=(.{8}).*", "sig=$1");
        assertThrows(IOException.class, () -> verify(jar, cut, pub, 0));
        String badBase64 = sig.replaceAll("sig=.*", "sig=!!!not-base64!!!");
        assertEquals("bad signature or key encoding", message(jar, badBase64, pub, 0));
        // ключ не той длины
        assertTrue(message(jar, sig, "AAAA", 0).contains("32 bytes"));
    }

    @Test
    void signingRefusesWithoutBuildTime() throws Exception{
        Path jar = dir.resolve("nobuildtime.jar");
        try(ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jar))){
            zip.putNextEntry(new ZipEntry("payload.txt"));
            zip.write(1);
            zip.closeEntry();
        }
        Process proc = new ProcessBuilder(Paths.get(System.getProperty("java.home"), "bin", "java").toString(), script.toString(),
            "sign", keyFile.toString(), "desktop", jar.toString()).start();
        proc.getInputStream().readAllBytes();
        proc.getErrorStream().readAllBytes();
        assertNotEquals(0, proc.waitFor(), "без buildTime подписывать нельзя: клиент не сможет проверить откат");
        assertFalse(Files.exists(jar.resolveSibling("nobuildtime.jar.sig")));
    }

    @Test
    void keygenNeverOverwritesAKey() throws Exception{
        Process proc = new ProcessBuilder(Paths.get(System.getProperty("java.home"), "bin", "java").toString(), script.toString(),
            "keygen", keyFile.toString()).start();
        proc.getInputStream().readAllBytes();
        proc.getErrorStream().readAllBytes();
        assertNotEquals(0, proc.waitFor(), "существующий ключ релизов не перезаписывается");
    }
}
