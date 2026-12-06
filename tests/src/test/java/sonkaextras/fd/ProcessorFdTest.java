package sonkaextras.fd;

import arc.util.*;
import mindustry.content.*;
import mindustry.core.GameState.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.logic.*;
import mindustry.world.*;
import mindustry.world.blocks.logic.LogicBlock.*;
import org.junit.jupiter.api.*;
import test.ApplicationTests;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * ProcessorUse / ProcessorStatus на НАСТОЯЩЕМ движке: настоящий процессор с кодом, настоящий LExecutor с переменными.
 * Рисование и мышь в headless не проверяются - проверяем то, из чего они собраны: разбор getblock/setblock
 * (литералы, переменные, комментарии, нумерация строк), линки и палитру флагов.
 */
public class ProcessorFdTest{
    @BeforeAll
    public static void launch(){
        ApplicationTests.launchApplication(true);
    }

    @BeforeEach
    void setup(){
        Time.setDeltaProvider(() -> 1f);
        logic.reset();
        state.set(State.playing);
        state.rules.limitMapArea = false;
        state.rules.fog = false;
        Tiles tiles = world.resize(60, 60);
        world.beginMapLoad();
        tiles.fill();
        world.endMapLoad();
    }

    LogicBuild processor(int x, int y, String code){
        world.tile(x, y).setBlock(Blocks.microProcessor, Team.sharded, 0);
        LogicBuild b = (LogicBuild)world.tile(x, y).build;
        b.updateCode(code);
        return b;
    }

    static LVar named(LogicBuild p, String name){
        for(LVar v : p.executor.vars){
            if(v != null && name.equals(v.name)) return v;
        }
        return fail("нет переменной " + name);
    }

    static void setNum(LVar v, double value){
        v.isobj = false;
        v.numval = value;
    }

    @Test
    void literalCoordinatesFindTheLine(){
        LogicBuild p = processor(10, 10, "set a 1\n#getblock block r 5 7\ngetblock block r 5 7\nend");
        //строка 1 - закомментированная, настоящее обращение на строке 2
        assertEquals(2, ProcessorUse.codeLine(p.executor, p.code, 5, 7));
        assertEquals(-1, ProcessorUse.codeLine(p.executor, p.code, 5, 8));
        assertEquals(-1, ProcessorUse.codeLine(p.executor, p.code, 7, 5), "x и y не путаются местами");
    }

    @Test
    void setblockAlsoCounts(){
        LogicBuild p = processor(10, 10, "setblock floor stone 3 4 @derelict 0\nend");
        assertEquals(0, ProcessorUse.codeLine(p.executor, p.code, 3, 4));
    }

    @Test
    void variableCoordinateUsesCurrentValue(){
        LogicBuild p = processor(10, 10, "set x 12\nset y 13\ngetblock block r x y\nend");
        //переменные ещё не посчитаны (процессор не исполнялся): 0,0 - нечего подсвечивать
        assertEquals(-1, ProcessorUse.codeLine(p.executor, p.code, 12, 13));
        //как после выполнения set: числовое значение, а не объект (по умолчанию переменная - «null-объект»)
        setNum(named(p, "x"), 12);
        setNum(named(p, "y"), 13);
        assertEquals(2, ProcessorUse.codeLine(p.executor, p.code, 12, 13));
        assertEquals(-1, ProcessorUse.codeLine(p.executor, p.code, 12, 14));
    }

    @Test
    void shortOrForeignRowsAreIgnored(){
        assertFalse(ProcessorUse.matches(null, "getblock block r 5", 5, 7), "не хватает токенов");
        assertFalse(ProcessorUse.matches(null, "sensor r block @copper", 5, 7));
        assertFalse(ProcessorUse.matches(null, "   ", 5, 7));
        assertFalse(ProcessorUse.matches(null, "getblock block r x y", 5, 7), "переменные без executor не читаются");
        assertEquals(-1, ProcessorUse.codeLine(null, null, 5, 7));
        assertEquals(-1, ProcessorUse.codeLine(null, "", 5, 7));
    }

    @Test
    void hugeCodeIsNotParsed(){
        String code = "getblock block r 5 7\n" + "x".repeat(ProcessorUse.MAX_CODE_CHARS);
        assertEquals(-1, ProcessorUse.codeLine(null, code, 5, 7));
    }

    @Test
    void linksAreDetected(){
        LogicBuild p = processor(10, 10, "end");
        world.tile(20, 20).setBlock(Blocks.duo, Team.sharded, 0);
        p.links.add(new LogicLink(20, 20, "duo1", true));
        assertTrue(ProcessorUse.linksTo(p, 20, 20));
        assertFalse(ProcessorUse.linksTo(p, 21, 20));
    }

    @Test
    void flagPaletteWrapsAndNegativeIsSafe(){
        assertSame(ProcessorStatus.flagColors[0], ProcessorStatus.flagColor(0));
        assertSame(ProcessorStatus.flagColors[3], ProcessorStatus.flagColor(11));
        assertSame(ProcessorStatus.flagColors[7], ProcessorStatus.flagColor(-1));
        assertEquals("42", ProcessorStatus.flagText(42));
        assertEquals("42", ProcessorStatus.flagText(42.00001));
        assertEquals("1.5", ProcessorStatus.flagText(1.5).replaceAll("0+$", ""));
    }
}
