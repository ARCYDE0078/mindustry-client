package sonkaextras.fd;

import arc.*;
import org.junit.jupiter.api.*;
import test.ApplicationTests;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Решения «умной прозрачности» ({@link SmartTransparency}) на настоящих настройках движка: когда рисуем свой юнит
 * полупрозрачным и когда шлём другим клиентам флаг ASSISTING. Сами рисование ({@code UnitComp.draw}) и отправка
 * ({@code Main.floatEmbed}) - в игре.
 */
public class SmartTransparencyTest{
    @BeforeAll
    public static void launch(){
        ApplicationTests.launchApplication(true);
    }

    @BeforeEach
    @AfterEach
    void clean(){
        Core.settings.remove(SmartTransparency.key);
    }

    @Test
    void offByDefault(){
        assertFalse(SmartTransparency.enabled());
        assertFalse(SmartTransparency.sendAssistFlag(false), "без настройки и без AssistPath флаг не шлём - как раньше");
        assertFalse(SmartTransparency.fadeLocalUnit(true, false));
    }

    @Test
    void realAssistantAlwaysSendsFlag(){
        assertTrue(SmartTransparency.sendAssistFlag(true), "следование за игроком (AssistPath) шлёт флаг и без настройки");
        Core.settings.put(SmartTransparency.key, true);
        assertTrue(SmartTransparency.sendAssistFlag(true));
    }

    @Test
    void settingAddsFlagWithoutAssist(){
        Core.settings.put(SmartTransparency.key, true);
        assertTrue(SmartTransparency.enabled());
        assertTrue(SmartTransparency.sendAssistFlag(false), "прозрачность включена - другие клиенты тоже видят нас полупрозрачным");
    }

    @Test
    void fadesOnlyOwnNonModdedUnitWhenEnabled(){
        Core.settings.put(SmartTransparency.key, true);
        assertTrue(SmartTransparency.fadeLocalUnit(true, false));
        assertFalse(SmartTransparency.fadeLocalUnit(false, false), "чужих юнитов эта настройка не трогает (у них свой флаг assisting)");
        assertFalse(SmartTransparency.fadeLocalUnit(true, true), "модовые юниты частичную прозрачность не применяют");
    }

    @Test
    void turningItOffRestoresEverything(){
        Core.settings.put(SmartTransparency.key, true);
        Core.settings.put(SmartTransparency.key, false);
        assertFalse(SmartTransparency.sendAssistFlag(false));
        assertFalse(SmartTransparency.fadeLocalUnit(true, false));
    }
}
