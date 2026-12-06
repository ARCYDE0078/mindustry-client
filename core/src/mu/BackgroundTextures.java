package mu;

import arc.func.Boolf;
import arc.struct.Seq;
import arc.util.Nullable;

/**
 * Список текстур для {@code Rules.backgroundTexture} (фон карты поверх «Empty»-клеток, рисуется
 * {@code Renderer.drawBackground}). Ваниль даёт только строку-путь в JSON правил, без выбора -
 * мапперу приходилось помнить пути вручную (идея из GL/fk4b: диалог выбора текстуры фона).
 * <p>
 * sonka: список ЗАКРЫТЫЙ - только png, которые движок реально поставляет в {@code sprites/}
 * (и которые Renderer умеет грузить: он берёт только {@code .png}). Произвольные файлы не
 * сканируем: путь в правилах карты уходит игрокам, а чужой путь у них не найдётся (Renderer
 * молча не рисует несуществующий фон). Логика вынесена из диалога отдельной чистой функцией,
 * чтобы её можно было проверить без UI.
 */
public final class BackgroundTextures{
    /** Кандидаты в порядке показа. noiseAlpha/distortAlpha - маски прозрачности, как фон не годятся. */
    public static final String[] CANDIDATES = {
    "sprites/space.png",
    "sprites/clouds.png",
    "sprites/fog.png",
    "sprites/noise.png",
    "sprites/rays.png",
    "sprites/caustics.png",
    };

    private BackgroundTextures(){
    }

    /**
     * Какие текстуры предлагать. {@code exists} - проверка наличия файла (в игре это
     * {@code assets.getFileHandleResolver().resolve(path).exists()}, в тесте - заглушка).
     * Если карта уже задала текстуру вне списка (свой мод/путь), она ставится первой, чтобы её
     * было видно и можно было заменить, а не терялась молча при открытии диалога.
     */
    public static Seq<String> available(Boolf<String> exists, @Nullable String current){
        Seq<String> out = new Seq<>();
        for(String path : CANDIDATES){
            if(exists.get(path)) out.add(path);
        }
        if(current != null && !current.isEmpty() && !out.contains(current, false)){
            out.insert(0, current);
        }
        return out;
    }

    /** Короткая подпись кнопки: имя файла без каталога и расширения («sprites/space.png» → «space»). */
    public static String label(String path){
        int slash = path.lastIndexOf('/');
        String name = slash >= 0 ? path.substring(slash + 1) : path;
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }
}
