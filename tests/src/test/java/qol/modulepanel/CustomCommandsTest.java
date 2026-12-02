package qol.modulepanel;

import arc.struct.Seq;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Хранение своих кнопок-команд панели модулей. */
public class CustomCommandsTest{
    @Test
    void roundTripKeepsIdsLabelsAndText(){
        Seq<CustomCommands.Cmd> in = Seq.with(
            new CustomCommands.Cmd("cmd-a", "Синхр", "/sync"),
            new CustomCommands.Cmd("cmd-b", "Идти", "!go 10 10")
        );
        Seq<CustomCommands.Cmd> out = CustomCommands.decode(CustomCommands.encode(in));
        assertEquals(2, out.size);
        for(int i = 0; i < 2; i++){
            assertEquals(in.get(i).id, out.get(i).id);
            assertEquals(in.get(i).label, out.get(i).label);
            assertEquals(in.get(i).text, out.get(i).text);
        }
    }

    @Test
    void emptyAndNullGiveNothing(){
        assertEquals(0, CustomCommands.decode("").size);
        assertEquals(0, CustomCommands.decode(null).size);
        assertEquals("", CustomCommands.encode(new Seq<>()));
    }

    @Test
    void separatorsInTextCannotBreakRecords(){
        Seq<CustomCommands.Cmd> in = Seq.with(
            new CustomCommands.Cmd("a", "до\tпосле", "строка\nдве"),
            new CustomCommands.Cmd("b", "x", "/sync")
        );
        Seq<CustomCommands.Cmd> out = CustomCommands.decode(CustomCommands.encode(in));
        assertEquals(2, out.size, "перевод строки и TAB внутри текста не плодят записи");
        assertEquals("b", out.get(1).id);
        assertEquals("/sync", out.get(1).text);
    }

    @Test
    void brokenLinesAndDuplicateIdsAreDropped(){
        String raw = "ok\tназвание\t/sync\n"
            + "мало полей\n"
            + "\tбез id\t/x\n"
            + "noText\tназвание\t\n"
            + "ok\tповтор\t/other\n"
            + "last\t\t/hello";
        Seq<CustomCommands.Cmd> out = CustomCommands.decode(raw);
        assertEquals(2, out.size);
        assertEquals("ok", out.get(0).id);
        assertEquals("/sync", out.get(0).text, "повтор id не перетирает первую запись");
        assertEquals("last", out.get(1).id);
        assertEquals("/hello", out.get(1).label, "пустая подпись заменяется текстом команды");
    }
}
