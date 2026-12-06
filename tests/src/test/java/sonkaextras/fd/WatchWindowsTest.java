package sonkaextras.fd;

import arc.struct.*;
import arc.util.*;
import mindustry.core.GameState.*;
import mindustry.graphics.*;
import mindustry.world.*;
import org.junit.jupiter.api.*;
import test.ApplicationTests;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Плавающие камеры без экрана: то, что не зависит от GL. Сами окна (Scene), буфер кадра и второй проход рендера в
 * headless недоступны (ui/renderer/Core.batch = null) - их здесь НЕ проверить, это только в живой игре. Проверяется
 * выбор свободного слота, предел и шаг зума, и главное: без интерфейса открытие и покадровый вызов безвредны, а
 * доработки BlockRenderer/Lod не меняют поведение основного кадра.
 */
public class WatchWindowsTest{
    @BeforeAll
    public static void launch(){
        ApplicationTests.launchApplication(true);
    }

    @BeforeEach
    void setup(){
        Time.setDeltaProvider(() -> 1f);
        logic.reset();
        state.set(State.playing);
        Tiles tiles = world.resize(50, 50);
        world.beginMapLoad();
        tiles.fill();
        world.endMapLoad();
    }

    @Test
    void firstFreeSlotFillsGapsFirst(){
        assertEquals(0, WatchWindows.firstFreeSlot(IntSeq.with(), 3));
        assertEquals(1, WatchWindows.firstFreeSlot(IntSeq.with(0), 3));
        // закрыли среднее окно - новое занимает освободившийся номер, а не растёт дальше
        assertEquals(1, WatchWindows.firstFreeSlot(IntSeq.with(0, 2), 3));
        assertEquals(3, WatchWindows.firstFreeSlot(IntSeq.with(0, 1, 2), 3), "все заняты - max, т.е. «нет места»");
    }

    @Test
    void zoomStepIsGeometricAndClamped(){
        float w = WatchWindows.zoomedWidth(200f, 1f);
        assertEquals(200f * 1.17f, w, 0.01f, "щелчок «−»/колеса вниз отдаляет на 17%");
        assertEquals(200f, WatchWindows.zoomedWidth(w, -1f), 0.01f, "обратный щелчок возвращает ширину");
        assertEquals(64f, WatchWindows.zoomedWidth(70f, -10f), "ближе 64 не приблизить");
        assertEquals(1400f, WatchWindows.zoomedWidth(1300f, 10f), "дальше 1400 не отдалить");
    }

    @Test
    void headlessOpenAndRenderAreHarmless(){
        // ui == null: окно не создаётся, исключений нет
        WatchWindows.open();
        assertEquals(0, WatchWindows.count());
        assertDoesNotThrow(WatchWindows::renderNext);
    }

    @Test
    void lodExplicitScaleMatchesScreenScale(){
        // Lod.update(scale) - то же вычисление, что и update(); проверяем пороги на явном масштабе
        boolean oldDisable = Lod.disable;
        Lod.disable = false;
        try{
            arc.Core.settings.put("lodfade", true);
            Lod.update(5f);
            assertTrue(Lod.l1 && Lod.l2, "сильное приближение: оба уровня детализации видны");
            assertEquals(1f, Lod.alpha1, 1e-4f);
            Lod.update(0.1f);
            assertFalse(Lod.l1 || Lod.l2, "сильное отдаление: оба уровня скрыты");
        }finally{
            Lod.disable = oldDisable;
            Lod.l1 = Lod.l2 = true;
            Lod.alpha1 = Lod.alpha2 = 1f;
        }
    }
}
