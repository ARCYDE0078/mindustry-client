package sonkaextras;

import arc.func.Cons;
import arc.graphics.Color;
import arc.scene.ui.ImageButton;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import arc.util.Nullable;
import mindustry.gen.Tex;
import mindustry.ui.Styles;

import static mindustry.Vars.playerColors;

/**
 * Расширенная палитра цветов игрока/ника вместо ванильных 16: оттенки по кругу (12 тонов) в 6 уровнях яркости и
 * насыщенности + ряд серых. Ванильные 16 цветов остаются отдельным блоком («стандартные») - они единственные, что
 * принимают серверы, проверяющие цвет игрока по списку ({@code NetClient}: «Chaotic Neutral»), поэтому их список
 * ({@link mindustry.Vars#playerColors}) не трогается.
 * <p>
 * Сервер принимает ЛЮБОЙ цвет игрока ({@code NetServer}: {@code player.color.set(packet.color)}), так что палитра - лишь
 * удобство; произвольный цвет выбирается пикером.
 */
public final class NickPalette{
    /** Число колонок сетки оттенков. */
    public static final int COLUMNS = 12;
    /** Уровни (насыщенность, яркость) строк сетки: от пастельных к тёмным. */
    private static final float[][] TONES = {
        {0.35f, 1.00f}, {0.70f, 1.00f}, {1.00f, 1.00f}, {1.00f, 0.78f}, {1.00f, 0.55f}, {0.60f, 0.42f},
    };
    private static final int GRAYS = 12;

    private static @Nullable Seq<Color> cache;

    private NickPalette(){
    }

    /** Все цвета расширенной палитры (без ванильных 16): тона × уровни, затем серые от белого к чёрному. */
    public static Seq<Color> extended(){
        if(cache != null) return cache;
        Seq<Color> out = new Seq<>();
        for(float[] tone : TONES){
            for(int h = 0; h < COLUMNS; h++){
                //Color() по умолчанию прозрачный, а fromHsv альфу не трогает: без явной единицы образец невидим, а выбранный цвет ушёл бы игроку с a=0
                out.add(new Color(0f, 0f, 0f, 1f).fromHsv(h * 360f / COLUMNS, tone[0], tone[1]));
            }
        }
        for(int g = 0; g < GRAYS; g++){
            float v = 1f - g / (float)(GRAYS - 1);
            out.add(new Color(v, v, v, 1f));
        }
        return cache = out;
    }

    /** {@code rrggbb} без решётки - формат цветовой метки ваниль-разметки. */
    public static String hex(Color c){
        return String.format("%06x", c.rgb888());
    }

    /** Цветовая метка ника: {@code [#rrggbb]}. */
    public static String tag(Color c){
        return "[#" + hex(c) + "]";
    }

    /**
     * Имя с цветовой меткой: {@code [#rrggbb]Ник}. Квадратная скобка в самом нике экранируется удвоением ({@code [[}) -
     * иначе введённое игроком {@code [red]} перекрасило бы имя само. {@code color == null} - без метки. Пустой ник - пустая строка.
     */
    public static String name(String base, @Nullable Color color){
        if(base == null || base.isEmpty()) return "";
        String escaped = base.replace("[", "[[");
        return color == null ? escaped : tag(color) + escaped;
    }

    /** Размер имени в БАЙТАХ utf-8: именно в них сервер считает лимит ({@code maxNameLength}). */
    public static int bytes(String name){
        return name.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
    }

    /**
     * Сетка образцов: сначала ванильные 16 (по 8 в ряд), затем расширенная палитра. Выбранный цвет подсвечен.
     * Таблица {@code t} очищается и заполняется заново - вызывающий может перестроить её при смене выбора.
     */
    public static void grid(Table t, Color selected, Cons<Color> picked){
        t.clear();
        t.defaults().size(34f).pad(1.5f);
        for(int i = 0; i < playerColors.length; i++){
            swatch(t, playerColors[i], selected, picked);
            if(i % 8 == 7) t.row();
        }
        t.row();
        t.image().color(arc.graphics.Color.gray).height(2f).colspan(COLUMNS).growX().pad(4f, 0f, 4f, 0f).row();
        Seq<Color> ext = extended();
        for(int i = 0; i < ext.size; i++){
            swatch(t, ext.get(i), selected, picked);
            if(i % COLUMNS == COLUMNS - 1) t.row();
        }
    }

    private static void swatch(Table t, Color color, Color selected, Cons<Color> picked){
        ImageButton b = t.button(Tex.whiteui, Styles.squareTogglei, 26, () -> picked.get(new Color(color))).get();
        b.getStyle().imageUpColor = color;
        b.setChecked(color.rgb888() == selected.rgb888());
    }
}
