package sonkaextras.fd;

import arc.*;
import arc.scene.*;
import arc.scene.event.*;
import arc.scene.ui.*;
import arc.scene.ui.layout.*;
import arc.struct.*;
import arc.util.*;
import mindustry.logic.*;
import mindustry.ui.*;
import mindustry.ui.dialogs.*;

import java.util.*;

import static mindustry.Vars.*;

/**
 * Помощники редактора логики: Ctrl+Z / Ctrl+Y (Ctrl+Shift+Z) по истории правок, полоска подсказок имён под полем ввода и
 * «Найти и заменить» по именам или по тексту. Порт {@code LogicEditor} из клиента fk4b (ветка FD); бэкапы кода оттуда НЕ
 * переносились - их делает MI2U.
 * <p>
 * Отличия от оригинала:
 * <ul>
 * <li>перед Ctrl+Z/Ctrl+Y несохранённая правка (последние &lt;20 тиков) сначала фиксируется в истории - иначе откат
 * перепрыгивал через неё и она пропадала из «вперёд»;</li>
 * <li>подсказки и переименование по имени пропускают строки {@code "..."}, комментарии {@code #...} и цвета {@code %rrggbb}:
 * слова из {@code print "hello world"} не становились «переменными»;</li>
 * <li>режим «по тексту» включается, если в искомом есть хоть один символ не из имени (а не только пробел/перевод строки);</li>
 * <li>ключ {@code sonka-logiceditor}; сама история ({@link History}), разбор имён и замена - чистые функции без UI, их проверяет тест.</li>
 * </ul>
 */
public final class LogicEditor{
    public static final String key = "sonka-logiceditor";
    static final int maxUndo = 40, maxSuggest = 8;

    static final ObjectSet<String> keywords = ObjectSet.with(
        "set", "op", "jump", "end", "getlink", "sensor", "control", "radar", "unit", "ubind", "ucontrol", "ulocate", "uradar",
        "print", "printflush", "draw", "drawflush", "read", "write", "getblock", "setblock", "lookup", "packcolor", "unpackcolor",
        "wait", "stop", "noop", "format", "spawn", "status", "setrule", "message", "cutscene", "effect", "explosion", "setrate",
        "fetch", "sync", "getflag", "setflag", "setprop", "exec", "play", "idle", "bind", "approach", "pathfind",
        "autoPathfind", "target", "targetp", "itemDrop", "itemTake", "payDrop", "payTake", "payEnter", "flag", "mine", "build",
        "within", "always", "equal", "notEqual", "lessThan", "lessThanEq", "greaterThan", "greaterThanEq", "strictEqual",
        "add", "sub", "mul", "div", "idiv", "mod", "pow", "land", "shl", "shr", "or", "and", "not", "xor", "max", "min",
        "angle", "len", "noise", "abs", "log", "log10", "sin", "cos", "tan", "asin", "acos", "atan", "floor", "ceil", "sqrt", "rand"
    );

    static final History history = new History();
    private static final Seq<String> names = new Seq<>();
    private static String namesFrom;
    private static boolean applying;
    private static float acc;

    private LogicEditor(){
    }

    public static boolean enabled(){
        return Core.settings.getBool(key, true);
    }

    // ---------- история правок (без UI) ----------

    /**
     * Состояния кода как тексты. {@code current} - последнее зафиксированное состояние, оно НЕ лежит в {@code undo}: туда
     * уходят только предыдущие. Правки руками фиксируются через {@link #observe}, программные (замена) - через {@link #commit}.
     */
    static final class History{
        final Seq<String> undo = new Seq<>(), redo = new Seq<>();
        String current = "";

        void reset(String code){
            undo.clear();
            redo.clear();
            current = code == null ? "" : code;
        }

        private static void push(Seq<String> stack, String code){
            if(stack.size >= maxUndo) stack.remove(0);
            stack.add(code);
        }

        /** Код поменялся рукой: прежнее состояние - в «назад», «вперёд» сбрасывается. */
        boolean observe(String now){
            if(now == null || now.equals(current)) return false;
            push(undo, current);
            redo.clear();
            current = now;
            return true;
        }

        /** Программная правка {@code before -> after}: до неё можно откатиться. */
        void commit(String before, String after){
            observe(before);
            push(undo, current);
            redo.clear();
            current = after;
        }

        /** @return код, на который надо переключиться, или {@code null}, если откатывать нечего */
        @Nullable String undo(String now){
            observe(now); //несохранённая правка сначала попадает в историю, иначе откат её перепрыгнет
            if(undo.isEmpty()) return null;
            push(redo, current);
            current = undo.pop();
            return current;
        }

        @Nullable String redo(String now){
            observe(now); //новая правка обнуляет «вперёд» - вернуть нечего
            if(redo.isEmpty()) return null;
            push(undo, current);
            current = redo.pop();
            return current;
        }
    }

    // ---------- разбор кода (без UI) ----------

    private static boolean isNameChar(char c){
        return Character.isLetterOrDigit(c) || c == '_' || c == '@';
    }

    interface Piece{
        /** @param name {@code true} - имя (слово), {@code false} - всё остальное: знаки, пробелы, строки, комментарии, цвета */
        void accept(String text, boolean name);
    }

    /** Режет код на имена и «остальное»; строки в кавычках, комментарии до конца строки и цвета {@code %rrggbb} - одним куском «остального». */
    static void scan(String code, Piece out){
        int i = 0, n = code.length();
        while(i < n){
            char c = code.charAt(i);
            int j;
            if(c == '"'){
                int end = code.indexOf('"', i + 1), eol = code.indexOf('\n', i + 1);
                //строка не переходит на следующую линию: незакрытая кавычка кончается вместе со строкой
                j = end >= 0 && (eol < 0 || end < eol) ? end + 1 : eol < 0 ? n : eol;
                out.accept(code.substring(i, j), false);
            }else if(c == '#'){
                j = code.indexOf('\n', i);
                if(j < 0) j = n;
                out.accept(code.substring(i, j), false);
            }else if(c == '%'){
                j = i + 1;
                while(j < n && isNameChar(code.charAt(j))) j++;
                out.accept(code.substring(i, j), false);
            }else if(isNameChar(c)){
                j = i + 1;
                while(j < n && isNameChar(code.charAt(j))) j++;
                out.accept(code.substring(i, j), true);
            }else{
                j = i + 1;
                out.accept(code.substring(i, j), false);
            }
            i = j;
        }
    }

    /** Число или что-то, начинающееся с цифры (0xFF, 1e3, 5): не имя переменной. */
    static boolean numberLike(String token){
        return token.isEmpty() || Character.isDigit(token.charAt(0));
    }

    /** Все имена из кода по алфавиту: без ключевых слов, чисел, {@code @встроенных}, строк и комментариев. */
    static Seq<String> collectNames(String code){
        ObjectSet<String> found = new ObjectSet<>();
        scan(code, (text, name) -> {
            if(name && text.charAt(0) != '@' && !numberLike(text) && !keywords.contains(text)) found.add(text);
        });
        Seq<String> result = found.toSeq();
        result.sort();
        return result;
    }

    /** Подсказки к набранному началу: без самого себя, по регистру нечувствительно, не больше {@code max}. */
    static Seq<String> match(Seq<String> all, String prefix, int max){
        Seq<String> out = new Seq<>();
        if(prefix == null || prefix.isEmpty() || numberLike(prefix)) return out;
        String lower = prefix.toLowerCase(Locale.ROOT);
        for(String name : all){
            if(out.size >= max) break;
            if(name.equals(prefix) || !name.toLowerCase(Locale.ROOT).startsWith(lower)) continue;
            out.add(name);
        }
        return out;
    }

    /** Режим «по тексту», если в искомом есть хоть один символ не из имени; иначе - по целым именам. */
    static boolean literalMode(String from){
        for(int i = 0; i < from.length(); i++){
            if(!isNameChar(from.charAt(i))) return true;
        }
        return false;
    }

    /** @param count в {@code count[0]} кладётся число замен */
    static String replaceTokens(String code, String from, String to, int[] count){
        StringBuilder out = new StringBuilder(code.length());
        scan(code, (text, name) -> {
            if(name && text.equals(from)){
                out.append(to);
                count[0]++;
            }else{
                out.append(text);
            }
        });
        return out.toString();
    }

    static String replaceLiteral(String code, String from, String to, int[] count){
        StringBuilder out = new StringBuilder(code.length());
        int i = 0;
        while(i < code.length()){
            int at = code.indexOf(from, i);
            if(at < 0){
                out.append(code, i, code.length());
                break;
            }
            out.append(code, i, at).append(to);
            count[0]++;
            i = at + from.length();
        }
        return out.toString();
    }

    /** @return новый код или {@code null}, если нечего заменять */
    static @Nullable String replaceAll(String code, String from, String to, int[] count){
        if(from == null || from.isEmpty()) return null;
        if(to == null) to = "";
        String next = literalMode(from) ? replaceLiteral(code, from, to, count) : replaceTokens(code, from, to, count);
        return count[0] <= 0 || next.equals(code) ? null : next;
    }

    // ---------- связь с диалогом логики ----------

    private static String safe(LCanvas canvas){
        if(canvas == null) return "";
        try{
            String code = canvas.save();
            return code == null ? "" : code;
        }catch(Throwable ignored){
            return history.current;
        }
    }

    public static void onOpen(LCanvas canvas){
        hideSuggest();
        applying = false;
        acc = 0f;
        namesFrom = null;
        history.reset(safe(canvas));
    }

    /** Раз за кадр диалога: через ~20 тиков после правки фиксирует её в истории. */
    public static void tick(LCanvas canvas){
        if(!enabled() || applying || canvas == null || ui == null || ui.logic == null || !ui.logic.isShown()) return;
        acc += Time.delta;
        if(acc < 20f) return;
        acc = 0f;
        history.observe(safe(canvas));
    }

    public static boolean undo(LCanvas canvas){
        if(!enabled() || canvas == null) return false;
        String code = history.undo(safe(canvas));
        return code != null && apply(canvas, code);
    }

    public static boolean redo(LCanvas canvas){
        if(!enabled() || canvas == null) return false;
        String code = history.redo(safe(canvas));
        return code != null && apply(canvas, code);
    }

    private static boolean apply(LCanvas canvas, String code){
        applying = true;
        try{
            canvas.load(code);
            namesFrom = null;
            return true;
        }catch(Throwable error){
            if(ui != null) ui.showException(error);
            history.reset(safe(canvas)); //загрузка не удалась - история уже не соответствует тому, что на экране
            return false;
        }finally{
            applying = false;
            hideSuggest();
        }
    }

    /** Вешается на каждое текстовое поле инструкции: при фокусе и вводе показывает подсказки имён. */
    public static void watch(TextField field){
        if(field == null) return;
        field.addListener(new FocusListener(){
            @Override
            public void keyboardFocusChanged(FocusEvent event, Element actor, boolean focusedNow){
                if(focusedNow){
                    showSuggest(field);
                }else{
                    Core.app.post(() -> {
                        if(Core.scene.getKeyboardFocus() != field) hideSuggest();
                    });
                }
            }
        });
        field.changed(() -> {
            if(Core.scene.getKeyboardFocus() == field) showSuggest(field);
        });
    }

    public static void hideSuggest(){
        if(ui == null || ui.logic == null || ui.logic.suggestBar == null) return;
        Table bar = ui.logic.suggestBar;
        bar.clearChildren();
        hideBar(bar);
    }

    private static void hideBar(Table bar){
        bar.visible = false;
        Cell<?> cell = ui.logic.getCell(bar);
        if(cell != null) cell.height(0f);
    }

    private static void showSuggest(TextField field){
        if(!enabled() || ui == null || ui.logic == null || ui.logic.suggestBar == null || field == null) return;
        String prefix = field.getText() == null ? "" : field.getText().trim();
        Table bar = ui.logic.suggestBar;
        bar.clearChildren();
        if(prefix.isEmpty() || numberLike(prefix)){
            hideBar(bar);
            return;
        }
        String code = safe(ui.logic.canvas);
        if(!code.equals(namesFrom)){
            namesFrom = code;
            names.set(collectNames(code));
        }
        Seq<String> hits = match(names, prefix, maxSuggest);
        if(hits.isEmpty()){
            hideBar(bar);
            return;
        }
        bar.left();
        for(String name : hits){
            TextButton button = bar.button(name, Styles.cleart, () -> {
                field.setText(name);
                field.setCursorPosition(name.length());
                field.requestKeyboard();
            }).height(30f).minWidth(64f).maxWidth(150f).padRight(2f).get();
            button.getLabel().setEllipsis(true);
        }
        bar.visible = true;
        Cell<?> cell = ui.logic.getCell(bar);
        if(cell != null) cell.height(34f);
        ui.logic.invalidate();
    }

    public static void openFind(LCanvas canvas){
        if(canvas == null) return;
        BaseDialog dialog = new BaseDialog("@client.sonka.logic.find");
        dialog.cont.defaults().pad(4f);
        TextField from = dialog.cont.field("", text -> {}).width(360f).get();
        from.setMessageText("@client.sonka.logic.findfrom");
        dialog.cont.row();
        TextField to = dialog.cont.field("", text -> {}).width(360f).get();
        to.setMessageText("@client.sonka.logic.findto");
        dialog.cont.row();
        dialog.buttons.button("@ok", () -> {
            int replaced = replace(canvas, from.getText(), to.getText());
            ui.showInfoToast(Core.bundle.format(replaced == 0 ? "client.sonka.logic.replacenone" : "client.sonka.logic.replaced", replaced), 1.4f);
            if(replaced > 0) dialog.hide();
        }).size(140f, 54f);
        dialog.addCloseButton();
        dialog.show();
        Core.app.post(from::requestKeyboard);
    }

    private static int replace(LCanvas canvas, String from, String to){
        String now = safe(canvas);
        int[] count = {0};
        String next = replaceAll(now, from, to, count);
        if(next == null) return 0;
        if(!apply(canvas, next)) return 0;
        history.commit(now, next);
        return count[0];
    }
}
