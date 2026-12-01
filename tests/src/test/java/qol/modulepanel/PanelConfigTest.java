package qol.modulepanel;

import arc.struct.Seq;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Хранение состава панели модулей: кодирование туда-обратно и терпимое чтение испорченных настроек. */
public class PanelConfigTest{
    @Test
    void roundTripKeepsOrderIconsAndLabels(){
        Seq<PanelConfig.Item> in = Seq.with(
            new PanelConfig.Item("control-helper-poly-split", "unit:poly", "Поли пополам"),
            new PanelConfig.Item("hub-MI2UI.MI2U", "", ""),
            new PanelConfig.Item("qol-quicktoggles-lock", "ui:eye", "")
        );
        Seq<PanelConfig.Item> out = PanelConfig.decode(PanelConfig.encode(in));
        assertEquals(3, out.size);
        for(int i = 0; i < 3; i++){
            assertEquals(in.get(i).id, out.get(i).id);
            assertEquals(in.get(i).icon, out.get(i).icon);
            assertEquals(in.get(i).label, out.get(i).label);
        }
    }

    @Test
    void emptyAndNullGiveEmptyPanel(){
        assertEquals(0, PanelConfig.decode("").size);
        assertEquals(0, PanelConfig.decode(null).size);
        assertEquals("", PanelConfig.encode(new Seq<>()));
    }

    @Test
    void separatorsInTextCannotBreakTheRecords(){
        Seq<PanelConfig.Item> in = Seq.with(
            new PanelConfig.Item("a", "", "строка\nс\tразделителями"),
            new PanelConfig.Item("b", "item:copper", "")
        );
        Seq<PanelConfig.Item> out = PanelConfig.decode(PanelConfig.encode(in));
        assertEquals(2, out.size);
        assertEquals("строка с разделителями", out.get(0).label);
        assertEquals("b", out.get(1).id);
        assertEquals("item:copper", out.get(1).icon);
    }

    @Test
    void duplicatesBlankLinesAndMissingFieldsAreTolerated(){
        Seq<PanelConfig.Item> out = PanelConfig.decode("x\n\n\t\ty\nx\ticon\tлишний повтор\nz\tui:add\n");
        assertEquals(2, out.size, "пустой id и повтор id пропускаются");
        assertEquals("x", out.get(0).id);
        assertEquals("", out.get(0).icon, "первое вхождение побеждает, поля по умолчанию пустые");
        assertEquals("z", out.get(1).id);
        assertEquals("ui:add", out.get(1).icon);
    }

    @Test
    void iconSpecSplitsKindAndName(){
        assertEquals("block", IconSpec.kind("block:conveyor"));
        assertEquals("conveyor", IconSpec.name("block:conveyor"));
        assertEquals("", IconSpec.kind(""));
        assertEquals("", IconSpec.kind("мусор"));
        assertEquals("", IconSpec.name("мусор"));
        assertEquals("unit:poly", IconSpec.make(IconSpec.UNIT, "poly"));
        //двоеточие в имени (контент модов) не ломает разбор: вид - всё до первого
        assertEquals("a:b", IconSpec.name("block:a:b"));
    }
}
