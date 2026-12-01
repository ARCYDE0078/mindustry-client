package qol.modulepanel;

import arc.graphics.g2d.TextureRegion;
import arc.scene.style.Drawable;
import arc.scene.style.TextureRegionDrawable;
import arc.struct.ObjectMap;
import arc.struct.Seq;
import arc.util.Nullable;
import mindustry.ctype.UnlockableContent;
import mindustry.gen.Icon;

import static mindustry.Vars.content;

/**
 * Иконка кнопки панели модулей в виде строки {@code вид:имя} (хранится в настройках): {@code ui:add} - значок
 * интерфейса ({@link Icon#icons}), {@code block:conveyor}, {@code item:copper}, {@code liquid:water},
 * {@code unit:poly} - спрайт контента по внутреннему имени. Пустая строка - иконка самого действия.
 * Строка, которую не удалось разрешить (мод с блоком убран), даёт null - вызывающий берёт иконку по умолчанию,
 * а запись в настройках остаётся нетронутой и оживает, когда контент вернётся.
 */
public final class IconSpec{
    public static final String UI = "ui", BLOCK = "block", ITEM = "item", LIQUID = "liquid", UNIT = "unit";
    public static final String[] KINDS = {UI, BLOCK, ITEM, LIQUID, UNIT};

    private static final ObjectMap<String, Drawable> cache = new ObjectMap<>();

    private IconSpec(){
    }

    public static String make(String kind, String name){
        return kind + ":" + name;
    }

    /** Вид иконки; пустая строка, если формат не распознан. */
    public static String kind(String spec){
        int i = spec == null ? -1 : spec.indexOf(':');
        return i <= 0 ? "" : spec.substring(0, i);
    }

    public static String name(String spec){
        int i = spec == null ? -1 : spec.indexOf(':');
        return i < 0 ? "" : spec.substring(i + 1);
    }

    /** Иконка по строке; null - пусто или не нашлось. */
    public static @Nullable Drawable resolve(@Nullable String spec){
        if(spec == null || spec.isEmpty()) return null;
        Drawable d = cache.get(spec);
        if(d != null) return d;
        d = lookup(kind(spec), name(spec));
        //не найденное не кэшируем: контент мог ещё не загрузиться, а на следующий кадр он уже есть
        if(d != null) cache.put(spec, d);
        return d;
    }

    private static @Nullable Drawable lookup(String kind, String name){
        if(name.isEmpty()) return null;
        switch(kind){
            case UI:
                return Icon.icons.get(name);
            case BLOCK:
                return region(content.block(name));
            case ITEM:
                return region(content.item(name));
            case LIQUID:
                return region(content.liquid(name));
            case UNIT:
                return region(content.unit(name));
            default:
                return null;
        }
    }

    private static @Nullable Drawable region(@Nullable UnlockableContent c){
        if(c == null) return null;
        TextureRegion r = c.uiIcon;
        return r != null && r.found() ? new TextureRegionDrawable(r) : null;
    }

    /** Одна клетка выбора иконки. */
    public static final class Entry{
        public final String spec, name;
        public final Drawable icon;

        Entry(String spec, String name, Drawable icon){
            this.spec = spec;
            this.name = name;
            this.icon = icon;
        }
    }

    /** Все иконки вида для окна выбора; блоки - только «рукотворные» (полы и стены карты не нужны). */
    public static Seq<Entry> entries(String kind){
        Seq<Entry> out = new Seq<>();
        switch(kind){
            case UI:
                for(var e : Icon.icons){
                    //«Small»-варианты - те же значки мельче, в выборе лишние
                    if(e.key.endsWith("Small")) continue;
                    out.add(new Entry(make(UI, e.key), e.key, e.value));
                }
                out.sort((a, b) -> a.name.compareTo(b.name));
                break;
            case BLOCK:
                content.blocks().each(b -> {
                    if(b.synthetic() && b.uiIcon != null && b.uiIcon.found()) out.add(entry(BLOCK, b));
                });
                break;
            case ITEM:
                content.items().each(i -> {
                    if(i.uiIcon != null && i.uiIcon.found()) out.add(entry(ITEM, i));
                });
                break;
            case LIQUID:
                content.liquids().each(l -> {
                    if(l.uiIcon != null && l.uiIcon.found()) out.add(entry(LIQUID, l));
                });
                break;
            case UNIT:
                content.units().each(u -> {
                    if(u.uiIcon != null && u.uiIcon.found()) out.add(entry(UNIT, u));
                });
                break;
            default:
                break;
        }
        return out;
    }

    private static Entry entry(String kind, UnlockableContent c){
        return new Entry(make(kind, c.name), c.localizedName + " (" + c.name + ")", new TextureRegionDrawable(c.uiIcon));
    }
}
