package sonkaextras.fd;

import arc.*;
import arc.graphics.*;
import mindustry.entities.bullet.*;
import mindustry.gen.*;
import org.junit.jupiter.api.*;
import test.ApplicationTests;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * «Скрыть эффекты выстрелов» на НАСТОЯЩЕМ движке (headless): флаг и итог настройки «эффекты», а главное - что при включённом
 * флаге след и свечение пули даже не доходят до рисования (в тестах нет ни рендерера, ни батча: без раннего выхода это NPE).
 */
public class HideEffectsTest{
    @BeforeAll
    public static void launch(){
        ApplicationTests.launchApplication(true);
    }

    @BeforeEach
    void setup(){
        Core.settings.remove(HideEffects.key);
        HideEffects.refresh();
    }

    @AfterEach
    void cleanup(){
        Core.settings.remove(HideEffects.key);
        HideEffects.refresh();
    }

    @Test
    void offByDefaultAndFollowsTheSetting(){
        assertFalse(HideEffects.get());
        assertFalse(HideEffects.active);

        Core.settings.put(HideEffects.key, true);
        assertFalse(HideEffects.active, "кэш обновляется раз за кадр, а не при записи настройки");
        HideEffects.refresh();
        assertTrue(HideEffects.active);
    }

    @Test
    void toggleFlipsAndPersists(){
        HideEffects.toggle();
        assertTrue(HideEffects.get());
        assertTrue(HideEffects.active);
        assertTrue(Core.settings.getBool(HideEffects.key, false));

        HideEffects.toggle();
        assertFalse(HideEffects.get());
        assertFalse(HideEffects.active);
    }

    @Test
    void effectsAreOnlyOnWhenBothAllow(){
        assertTrue(HideEffects.effectsEnabled(true));
        assertFalse(HideEffects.effectsEnabled(false), "ванильную настройку «эффекты» тумблер не включает");

        HideEffects.toggle();
        assertFalse(HideEffects.effectsEnabled(true), "тумблер гасит эффекты, даже если они включены в графике");
        assertFalse(HideEffects.effectsEnabled(false));
    }

    /**
     * В headless нет батча, поэтому {@code Draw.z()} внутри {@code drawTrail} падает с NPE. Это и есть проверка: пока тумблер
     * выключен, вызов ДОХОДИТ до рисования (падает), а при включённом - выходит раньше и молчит. Если арк когда-нибудь
     * сделает Draw безопасным без батча, первая половина не упадёт и тест будет пропущен, а не станет ложно-зелёным.
     * Свечение так не проверить: {@code Drawf.light} сам выходит при {@code renderer == null}.
     */
    @Test
    void bulletTrailIsSkippedWhileHidden(){
        BulletType type = new BasicBulletType(2f, 1f){{
            trailLength = 8;
            trailWidth = 2f;
            trailColor = Color.white;
        }};
        Bullet bullet = Bullet.create();
        bullet.type = type;
        bullet.trail = new mindustry.graphics.Trail(8);

        boolean reachesDraw;
        try{
            type.drawTrail(bullet);
            reachesDraw = false;
        }catch(NullPointerException e){
            reachesDraw = true;
        }
        assumeTrue(reachesDraw, "без батча рисование не падает - различить ранний выход нельзя");

        HideEffects.toggle();
        assertDoesNotThrow(() -> type.drawTrail(bullet));
    }
}
