package sonkaextras;

import arc.graphics.Color;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Палитра цвета ника/игрока и сборка имени с меткой [#rrggbb]. */
public class NickPaletteTest{
    @Test
    void extendedPaletteIsMuchBiggerThanVanilla16AndHasNoDuplicates(){
        var ext = NickPalette.extended();
        assertEquals(6 * NickPalette.COLUMNS + 12, ext.size);
        Set<Integer> seen = new HashSet<>();
        for(Color c : ext) seen.add(c.rgb888());
        assertTrue(seen.size() > 60, "цвета различимы, а не повторяются: " + seen.size());
    }

    @Test
    void everyExtendedColourIsOpaque(){
        //регрессия: fromHsv не трогает альфу, а new Color() прозрачный - образцы рисовались невидимыми
        for(arc.graphics.Color c : NickPalette.extended()){
            assertEquals(1f, c.a, 0f, "цвет " + NickPalette.hex(c) + " прозрачный");
        }
    }

    @Test
    void hueRowsAreNotBlack(){
        //первые 12 цветов - самый яркий ряд оттенков: ни один не чёрный
        for(int i = 0; i < NickPalette.COLUMNS; i++){
            assertNotEquals(0, NickPalette.extended().get(i).rgb888(), "образец " + i + " чёрный");
        }
    }

    @Test
    void tagIsLowercaseSixDigitHex(){
        assertEquals("[#ff8800]", NickPalette.tag(Color.valueOf("ff8800")));
        assertEquals("[#000000]", NickPalette.tag(Color.black));
        assertEquals("[#0a0b0c]", NickPalette.tag(Color.valueOf("0a0b0c")), "ведущие нули не теряются");
    }

    @Test
    void nameGetsTagAndBracketsInNickAreEscaped(){
        assertEquals("[#ff0000]Вася", NickPalette.name("Вася", Color.valueOf("ff0000")));
        assertEquals("Вася", NickPalette.name("Вася", null));
        assertEquals("[#00ff00]a[[red]b", NickPalette.name("a[red]b", Color.valueOf("00ff00")), "введённая разметка не красит имя сама");
        assertEquals("", NickPalette.name("", Color.red));
        assertEquals("", NickPalette.name(null, Color.red));
    }

    @Test
    void byteLimitCountsUtf8NotChars(){
        assertEquals(9 + 4, NickPalette.bytes(NickPalette.name("abcd", Color.red)));
        assertEquals(9 + 8, NickPalette.bytes(NickPalette.name("Вася", Color.red)), "кириллица - 2 байта на букву");
    }
}
