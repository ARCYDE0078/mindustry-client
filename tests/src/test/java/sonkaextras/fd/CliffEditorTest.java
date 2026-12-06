package sonkaextras.fd;

import arc.*;
import mindustry.content.*;
import mindustry.core.GameState.*;
import mindustry.world.*;
import org.junit.jupiter.api.*;
import test.ApplicationTests;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Правка сторон обрыва в редакторе ({@link CliffEditor}) на настоящих блоках и настройках движка. Панель настройки
 * (кнопки/превью) и вставка в палитру ({@code MapEditorDialog}) - в игре: в headless нет UI.
 */
public class CliffEditorTest{
    @BeforeAll
    public static void launch(){
        ApplicationTests.launchApplication(true);
    }

    @BeforeEach
    @AfterEach
    void clean(){
        Core.settings.remove(CliffEditor.key);
        CliffEditor.auto = true;
        CliffEditor.mask = 0;
        CliffEditor.apply();
        state.rules.editor = false;
    }

    private static void world60(){
        state.set(State.playing);
        Tiles tiles = world.resize(60, 60);
        world.beginMapLoad();
        tiles.fill();
        world.endMapLoad();
    }

    private static void enable(){
        Core.settings.put(CliffEditor.key, true);
        CliffEditor.apply();
    }

    @Test
    void offByDefaultLeavesBlockVanilla(){
        assertFalse(CliffEditor.enabled());
        assertFalse(Blocks.cliff.inEditor, "ваниль скрывает обрыв из палитры");
        assertFalse(Blocks.cliff.editorConfigurable);
        assertFalse(Blocks.cliff.saveConfig);

        world60();
        state.rules.editor = true;
        Tile tile = world.tile(10, 10);
        tile.data = 5;
        Blocks.cliff.placeEnded(tile, null, 0, 0xf0);
        assertEquals(5, tile.data, "без тумблера placeEnded обрыва ничего не меняет, даже в редакторе");
    }

    @Test
    void enablingExposesCliffAndDisablingRestoresIt(){
        enable();
        assertTrue(Blocks.cliff.inEditor);
        assertTrue(Blocks.cliff.editorConfigurable);
        assertTrue(Blocks.cliff.saveConfig);
        assertNull(Blocks.cliff.lastConfig, "по умолчанию «Авто»: конфиг пуст, маску считает placeEnded");

        Core.settings.put(CliffEditor.key, false);
        CliffEditor.apply();
        assertFalse(Blocks.cliff.inEditor);
        assertFalse(Blocks.cliff.editorConfigurable);
        assertFalse(Blocks.cliff.saveConfig);
    }

    @Test
    void autoMaskIsVanillaFormula(){
        world60();
        //угол карты: за краем - «стена», остаются соседи справа, справа-сверху, сверху
        assertEquals(0b0000_0111, CliffEditor.autoMask(world.tile(0, 0)));
        //посреди пустого поля открыты все 8 сторон
        assertEquals(0xff, CliffEditor.autoMask(world.tile(10, 10)));

        //статическая стена справа (бит 0) и обрыв сверху (бит 2) считаются стеной
        world.tile(11, 10).setBlock(Blocks.stoneWall);
        world.tile(10, 11).setBlock(Blocks.cliff);
        assertEquals(0xff & ~0b101, CliffEditor.autoMask(world.tile(10, 10)));
    }

    @Test
    void placeUsesManualMaskOrAutoOnlyInEditor(){
        world60();
        enable();
        Tile tile = world.tile(20, 20);

        state.rules.editor = false;
        tile.data = 3;
        Blocks.cliff.placeEnded(tile, null, 0, 0x31);
        assertEquals(3, tile.data, "в игре (не редактор) данные обрыва не трогаем - их ставит Build.beginPlace");

        state.rules.editor = true;
        Blocks.cliff.placeEnded(tile, null, 0, 0x31);
        assertEquals(0x31, tile.data & 0xff, "ручная маска из конфига");

        Blocks.cliff.placeEnded(tile, null, 0, null);
        assertEquals(0xff, tile.data & 0xff, "без конфига - авто по соседям (всё поле пустое)");
    }

    @Test
    void toggleSidesSwitchesAutoOffAndSyncsConfig(){
        enable();
        assertTrue(CliffEditor.auto);

        CliffEditor.toggleSide(0);
        CliffEditor.toggleSide(7);
        assertFalse(CliffEditor.auto);
        assertEquals(0x81, CliffEditor.mask);
        assertTrue(CliffEditor.side(7));
        assertFalse(CliffEditor.side(3));
        assertEquals(0x81, Blocks.cliff.lastConfig, "палитра/заливка/кисть берут маску из lastConfig блока");

        CliffEditor.toggleSide(0);
        assertEquals(0x80, CliffEditor.mask);

        CliffEditor.setAuto(true);
        assertNull(Blocks.cliff.lastConfig);
        assertEquals(0x80, CliffEditor.mask, "ручная маска запоминается при переключении в «Авто»");
    }

    @Test
    void pickingACliffTakesItsSides(){
        world60();
        Tile tile = world.tile(30, 30);
        tile.data = (byte)0xa5;

        CliffEditor.pick(tile);
        assertTrue(CliffEditor.auto, "без тумблера выбор не трогаем");

        enable();
        Blocks.cliff.editorPicked(tile);
        assertFalse(CliffEditor.auto);
        assertEquals(0xa5, CliffEditor.mask);
        assertEquals(0xa5, Blocks.cliff.lastConfig);
    }
}
