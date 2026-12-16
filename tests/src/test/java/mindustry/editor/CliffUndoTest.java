package mindustry.editor;

import arc.*;
import mindustry.content.*;
import mindustry.core.GameState.*;
import mindustry.world.*;
import org.junit.jupiter.api.*;
import sonkaextras.fd.*;
import test.ApplicationTests;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;

/** Соседи обрыва, поправленные {@link CliffEditor}, возвращаются отменой редактора. */
public class CliffUndoTest{
    @BeforeAll
    public static void launch(){
        ApplicationTests.launchApplication(true);
    }

    @Test
    void undoAndRedoRestoreNeighbourSides(){
        state.set(State.playing);
        Tiles tiles = world.resize(30, 30);
        world.beginMapLoad();
        tiles.fill();
        world.endMapLoad();

        MapEditor old = editor;
        editor = new MapEditor();
        //в headless перерисовывать нечего
        editor.renderer = new EditorRenderer(){
            @Override
            void updateStatic(int x, int y){}

            @Override
            void updateBlock(Tile tile){}
        };
        Core.settings.put(CliffEditor.key, true);
        CliffEditor.auto = true;
        CliffEditor.apply();
        //как в диалоге редактора карт: состояние «меню»
        state.set(State.menu);
        try{
            Tile first = world.tile(10, 10);
            first.setBlock(Blocks.cliff);
            Blocks.cliff.placeEnded(first, null, 0, null);
            editor.flushOp();
            assertEquals(0xff, first.data & 0xff);

            Tile second = world.tile(11, 10);
            second.setBlock(Blocks.cliff);
            Blocks.cliff.placeEnded(second, null, 0, null);
            editor.flushOp();
            assertEquals(0xfe, first.data & 0xff, "потерял правую грань");

            editor.undo();
            assertEquals(0xff, first.data & 0xff);
            editor.redo();
            assertEquals(0xfe, first.data & 0xff);
        }finally{
            Core.settings.remove(CliffEditor.key);
            CliffEditor.apply();
            editor = old;
        }
    }
}
