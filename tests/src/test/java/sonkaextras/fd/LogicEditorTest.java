package sonkaextras.fd;

import arc.*;
import arc.struct.*;
import org.junit.jupiter.api.*;
import test.ApplicationTests;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Редактор логики без UI: история правок (Ctrl+Z/Ctrl+Y), разбор имён для подсказок и «найти и заменить». Диалог логики в
 * headless не поднять, поэтому проверяется чистая логика - ровно то, что на экране потом лишь рисуется.
 */
public class LogicEditorTest{
    @BeforeAll
    public static void launch(){
        ApplicationTests.launchApplication(true);
    }

    @BeforeEach
    @AfterEach
    void reset(){
        Core.settings.remove(LogicEditor.key);
        LogicEditor.history.reset("");
    }

    @Test
    void enabledByDefault(){
        assertTrue(LogicEditor.enabled());
        Core.settings.put(LogicEditor.key, false);
        assertFalse(LogicEditor.enabled());
    }

    @Test
    void undoAndRedoWalkTheHistory(){
        LogicEditor.History h = LogicEditor.history;
        h.reset("a");
        h.observe("b");
        h.observe("c");

        assertEquals("b", h.undo("c"));
        assertEquals("a", h.undo("b"));
        assertNull(h.undo("a"), "дальше начала не откатить");

        assertEquals("b", h.redo("a"));
        assertEquals("c", h.redo("b"));
        assertNull(h.redo("c"), "дальше конца не вернуть");
    }

    @Test
    void unsavedEditIsNotLostByUndo(){
        LogicEditor.History h = LogicEditor.history;
        h.reset("a");
        //правка «b» ещё не дошла до tick (меньше 20 тиков), а игрок уже жмёт Ctrl+Z
        assertEquals("a", h.undo("b"), "откат ведёт к прежнему коду, а не перепрыгивает через «b»");
        assertEquals("b", h.redo("a"), "и «b» не потерялось - оно доступно через «вперёд»");
    }

    @Test
    void newEditClearsRedo(){
        LogicEditor.History h = LogicEditor.history;
        h.reset("a");
        h.observe("b");
        assertEquals("a", h.undo("b"));
        h.observe("x");
        assertNull(h.redo("x"), "после новой правки «вперёд» уже не про то, что было");
        assertEquals("a", h.undo("x"));
    }

    @Test
    void historyIsCapped(){
        LogicEditor.History h = LogicEditor.history;
        h.reset("0");
        for(int i = 1; i <= LogicEditor.maxUndo + 10; i++) h.observe(String.valueOf(i));
        assertEquals(LogicEditor.maxUndo, h.undo.size);
        //самые старые отброшены: назад можно дойти ровно maxUndo раз
        int steps = 0;
        String now = String.valueOf(LogicEditor.maxUndo + 10);
        for(String back; (back = h.undo(now)) != null; now = back) steps++;
        assertEquals(LogicEditor.maxUndo, steps);
    }

    @Test
    void programmaticReplaceCanBeUndone(){
        LogicEditor.History h = LogicEditor.history;
        h.reset("set x 1");
        h.commit("set x 1", "set y 1");
        assertEquals("set x 1", h.undo("set y 1"));
        assertEquals("set y 1", h.redo("set x 1"));
    }

    @Test
    void namesSkipKeywordsNumbersStringsAndComments(){
        String code = """
            set count 10
            op add count count 1
            print "hello world"
            # note about secret
            set c %ff00aa
            sensor hp unit1 @health
            jump 0 lessThan count 0xFF
            """;
        Seq<String> names = LogicEditor.collectNames(code);
        assertEquals(Seq.with("c", "count", "hp", "unit1"), names,
            "слова из строк и комментариев, цвет %ff00aa, числа, @встроенные и ключевые слова - не переменные");
    }

    @Test
    void matchIsCaseInsensitivePrefixWithoutTheWordItself(){
        Seq<String> all = Seq.with("Core", "count", "counter", "x");
        assertEquals(Seq.with("Core", "count", "counter"), LogicEditor.match(all, "co", 8));
        assertEquals(Seq.with("counter"), LogicEditor.match(all, "count", 8), "уже набранное слово себя не предлагает");
        assertEquals(Seq.with("Core", "count"), LogicEditor.match(all, "co", 2), "не больше max");
        assertTrue(LogicEditor.match(all, "", 8).isEmpty());
        assertTrue(LogicEditor.match(all, "12", 8).isEmpty(), "числа не дополняются");
    }

    @Test
    void replaceByNameTouchesWholeWordsOnly(){
        int[] count = {0};
        String code = "set a 1\nop add a a total\nprint \"a is a\"\n# a\nset ab a";
        String out = LogicEditor.replaceAll(code, "a", "val", count);
        assertEquals("set val 1\nop add val val total\nprint \"a is a\"\n# a\nset ab val", out,
            "«ab» и текст в строке/комментарии не тронуты");
        assertEquals(4, count[0]);
    }

    @Test
    void replaceByTextWorksWithSpacesAndSymbols(){
        int[] count = {0};
        String out = LogicEditor.replaceAll("op add x x 1\nop add y y 1", "op add", "op sub", count);
        assertEquals("op sub x x 1\nop sub y y 1", out);
        assertEquals(2, count[0]);

        count[0] = 0;
        assertEquals("a+b", LogicEditor.replaceAll("a-b", "-", "+", count), "знак - тоже режим «по тексту»");
        assertEquals(1, count[0]);
    }

    @Test
    void replaceReturnsNullWhenNothingToDo(){
        int[] count = {0};
        assertNull(LogicEditor.replaceAll("set a 1", "zzz", "q", count));
        assertNull(LogicEditor.replaceAll("set a 1", "", "q", count));
        assertNull(LogicEditor.replaceAll("set a 1", "a", "a", count), "замена на то же самое - не правка");
    }
}
