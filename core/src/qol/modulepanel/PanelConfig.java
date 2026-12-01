package qol.modulepanel;

import arc.struct.ObjectSet;
import arc.struct.Seq;

/**
 * Состав панели модулей в виде текста для {@code Core.settings}: запись на строку, поля через табуляцию
 * ({@code id TAB иконка TAB подпись}). Отдельный класс без зависимостей от движка, чтобы кодирование
 * проверялось обычным тестом. Читается терпимо: пустые строки, строки без id и повторы id пропускаются,
 * недостающие поля - пустые (иконка «по умолчанию», подпись «как у действия»).
 */
public final class PanelConfig{
    private PanelConfig(){
    }

    public static final class Item{
        public final String id;
        /** Спецификация иконки (см. {@link IconSpec}); пусто - иконка действия. */
        public String icon;
        /** Своя подпись; пусто - название действия. */
        public String label;

        public Item(String id, String icon, String label){
            this.id = id;
            this.icon = icon == null ? "" : icon;
            this.label = label == null ? "" : label;
        }
    }

    public static Seq<Item> decode(String raw){
        Seq<Item> out = new Seq<>();
        if(raw == null || raw.isEmpty()) return out;
        ObjectSet<String> seen = new ObjectSet<>();
        for(String line : raw.split("\n", -1)){
            if(line.isEmpty()) continue;
            String[] f = line.split("\t", -1);
            String id = f[0].trim();
            if(id.isEmpty() || !seen.add(id)) continue;
            out.add(new Item(id, f.length > 1 ? f[1].trim() : "", f.length > 2 ? f[2] : ""));
        }
        return out;
    }

    public static String encode(Seq<Item> items){
        StringBuilder sb = new StringBuilder();
        for(Item it : items){
            if(sb.length() > 0) sb.append('\n');
            sb.append(clean(it.id)).append('\t').append(clean(it.icon)).append('\t').append(clean(it.label));
        }
        return sb.toString();
    }

    /** Разделители в полях не допускаются: заменяются пробелом. */
    public static String clean(String s){
        if(s == null) return "";
        return s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }
}
