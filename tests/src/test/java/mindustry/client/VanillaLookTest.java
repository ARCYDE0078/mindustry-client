package mindustry.client;

import arc.input.*;
import org.junit.jupiter.api.*;

import java.lang.reflect.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** //sonka: списки «ванильного вида» живут строками - переименование бинда или настройки молча ломает режим. */
public class VanillaLookTest{

    @Test
    void everyVanillaKeyIsRegisteredBind() throws Exception{
        Class.forName("mindustry.input.Binding");
        Field field = VanillaLook.class.getDeclaredField("vanillaKeySet");
        field.setAccessible(true);

        Set<String> missing = new TreeSet<>();
        for(Object name : (Set<?>)field.get(null)) missing.add((String)name);
        for(KeyBind bind : KeyBind.all) missing.remove(bind.name);

        assertEquals(Collections.emptySet(), missing, "в ванильном списке клавиши, которых нет в игре");
    }

    @Test
    void overridesNeverTouchVanillaSettings(){
        for(String name : VanillaLook.overrides().keySet()){
            assertFalse(VanillaLook.isVanillaSetting(name), "галочка игры перестанет работать: " + name);
        }
    }
}
