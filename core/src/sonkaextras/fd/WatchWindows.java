package sonkaextras.fd;

import arc.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.graphics.gl.*;
import arc.input.*;
import arc.math.*;
import arc.scene.*;
import arc.scene.event.*;
import arc.scene.ui.layout.*;
import arc.struct.*;
import arc.util.*;
import mindustry.core.World;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.ui.*;
import mindustry.ui.dialogs.*;

import java.util.Locale;

import static mindustry.Vars.*;

/**
 * Плавающие камеры: до трёх окон поверх HUD, каждое показывает свой кусок мира (или следит за игроком). Порт
 * {@code WatchWindows} из клиента fk4b (ветка FD, окно и ввод дословно); рисует {@code Renderer.drawWatchView} - мир второй
 * камерой в буфер 480x270, не больше ОДНОГО окна за кадр по кругу, поэтому три окна стоят как один лишний кадр на три.
 * <p>
 * Отличия {@code sonka:} класс в {@code sonkaextras.fd}, открывается кнопкой в «Функциях клиента» (по умолчанию ничего не
 * открыто и ничего не рисуется), слот и зум вынесены в чистые функции ради тестов, без интерфейса (headless) не работает.
 */
public final class WatchWindows{
    static final int maxWindows = 3, textureWidth = 480, textureHeight = 270;
    private static final Seq<WatchWindow> windows = new Seq<>();
    private static int nextWindow;

    static{
        Events.on(WorldLoadEvent.class, e -> closeAll());
        Events.on(ResetEvent.class, e -> closeAll());
        Events.on(DisposeEvent.class, e -> closeAll());
    }

    private WatchWindows(){}

    /** Сколько окон открыто сейчас. */
    public static int count(){
        return windows.size;
    }

    /** Первый номер окна от 0, которого нет среди занятых; {@code max}, если заняты все. */
    static int firstFreeSlot(IntSeq taken, int max){
        int slot = 0;
        for(; slot < max; slot++){
            if(!taken.contains(slot)) break;
        }
        return slot;
    }

    /** Новая ширина обзора после прокрутки: шаг 1.17 на щелчок, в пределах 64..1400 (около 8 до 175 тайлов). */
    static float zoomedWidth(float width, float amount){
        return Mathf.clamp(width * Mathf.pow(1.17f, amount), 64f, 1400f);
    }

    public static void open(){
        if(ui == null || ui.hudGroup == null || !state.isGame() || world.width() == 0) return;
        if(windows.size >= maxWindows){
            ui.showInfoFade(Core.bundle.get("client.watch.limit"));
            return;
        }

        IntSeq taken = new IntSeq();
        for(WatchWindow window : windows) taken.add(window.slot);
        int slot = firstFreeSlot(taken, maxWindows);
        var window = new WatchWindow(slot);
        windows.add(window);
        ui.hudGroup.addChild(window);
        window.pack();
        float stepX = window.getWidth() + 10f, stepY = window.getHeight() + 10f;
        int columns = Math.max(1, (int)((ui.hudGroup.getWidth() - 24f) / stepX));
        window.setPosition(ui.hudGroup.getWidth() - window.getWidth() - 12f - (slot % columns) * stepX,
            ui.hudGroup.getHeight() - window.getHeight() - 70f - (slot / columns) * stepY);
        window.clamp();
    }

    public static void renderNext(){
        if(windows.isEmpty() || ui == null || ui.hudfrag == null || !ui.hudfrag.shown || world.width() == 0) return;
        // Render at most one extra viewport per frame, rotating through the open windows.
        nextWindow %= windows.size;
        windows.get(nextWindow++).capture();
    }

    private static void closeAll(){
        while(windows.any()) windows.peek().close();
        nextWindow = 0;
    }

    private static boolean visiblePlayer(Player other){
        return other.isAdded() && !other.dead() && !other.unit().inFogTo(player.team());
    }

    private static String displayName(Player other){
        return Strings.stripColors(other.name).replace('\n', ' ').replace('\r', ' ');
    }

    private static class WatchWindow extends Table{
        final int slot;
        final Camera view = new Camera();
        final Element canvas;
        final TextureRegion picture = new TextureRegion();
        @Nullable FrameBuffer buffer;
        @Nullable Player following;
        @Nullable BaseDialog playerPicker;
        float layoutWidth;

        WatchWindow(int slot){
            this.slot = slot;
            view.position.set(Core.camera.position);
            setViewWidth(Mathf.clamp(Core.camera.width * 0.65f, 96f, 480f));

            background(Tex.pane);
            touchable = Touchable.enabled;
            margin(4f);
            visible(() -> ui.hudfrag.shown);
            addCaptureListener(new InputListener(){
                @Override
                public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode button){
                    toFront();
                    return false;
                }
            });

            table(head -> {
                var grip = head.image(Icon.move).size(20f).padRight(4f).get();
                grip.touchable = Touchable.enabled;
                var title = head.label(this::title).growX().minWidth(0f).left().get();
                title.setFontScale(0.75f);
                title.setEllipsis(true);
                title.touchable = Touchable.enabled;
                var moveWindow = drag(true);
                grip.addListener(moveWindow);
                title.addListener(moveWindow);
                head.button(Icon.players, Styles.cleari, this::pickPlayer).size(28f).tooltip("@client.watch.follow");
                head.button(Icon.map, Styles.cleari, this::centerOnMainCamera).size(28f).tooltip("@client.watch.center");
                head.button(Icon.cancel, Styles.cleari, this::close).size(28f).tooltip("@client.watch.close");
            }).growX().row();

            canvas = new Element(){
                @Override
                public void draw(){
                    if(buffer == null) return;
                    Draw.color(Color.white, parentAlpha);
                    Draw.rect(picture, x + width / 2f, y + height / 2f, width, height);
                    Draw.color();
                }
            };
            canvas.touchable = Touchable.enabled;
            layoutWidth = canvasWidth();
            add(canvas).size(layoutWidth, layoutWidth * textureHeight / textureWidth).padTop(2f).row();
            canvas.addListener(drag(false));
            table(bar -> {
                bar.label(() -> viewTile()).growX().minWidth(0f).left().get().setFontScale(0.70f);
                bar.button("−", Styles.flatt, () -> zoom(1f)).size(34f, 25f).tooltip("@client.watch.zoomout");
                bar.button("+", Styles.flatt, () -> zoom(-1f)).size(34f, 25f).tooltip("@client.watch.zoomin");
            }).growX();

            update(() -> {
                float newWidth = canvasWidth();
                if(layoutWidth != newWidth){
                    layoutWidth = newWidth;
                    getCell(canvas).size(newWidth, newWidth * textureHeight / textureWidth);
                    pack();
                }
                clamp();
                if(Core.scene.getHoverElement() == canvas){
                    canvas.requestScroll();
                }else if(canvas.hasScroll()){
                    Core.scene.setScrollFocus(null);
                }
            });
        }

        private String title(){
            if(following == null) return Core.bundle.format("client.watch.title", slot + 1);
            return visiblePlayer(following) ? displayName(following)
                : Core.bundle.format("client.watch.waiting", displayName(following));
        }

        private String viewTile(){
            return World.toTile(view.position.x) + ", " + World.toTile(view.position.y);
        }

        private float canvasWidth(){
            return Mathf.clamp(ui.hudGroup.getWidth() - 16f, 140f, 320f);
        }

        private void clamp(){
            setPosition(Mathf.clamp(x, 0f, Math.max(0f, ui.hudGroup.getWidth() - getWidth())),
                Mathf.clamp(y, 0f, Math.max(0f, ui.hudGroup.getHeight() - getHeight())));
        }

        private InputListener drag(boolean moveWindow){
            return new InputListener(){
                float lastX, lastY;
                int activePointer = -1;

                @Override
                public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode button){
                    if(button != KeyCode.mouseLeft || activePointer != -1) return false;
                    activePointer = pointer;
                    lastX = event.stageX;
                    lastY = event.stageY;
                    return true;
                }

                @Override
                public void touchDragged(InputEvent event, float x, float y, int pointer){
                    if(activePointer != pointer) return;
                    float dx = event.stageX - lastX, dy = event.stageY - lastY;
                    lastX = event.stageX;
                    lastY = event.stageY;
                    if(moveWindow){
                        moveBy(dx, dy);
                        clamp();
                    }else{
                        following = null;
                        view.position.add(-dx * view.width / canvas.getWidth(), -dy * view.height / canvas.getHeight());
                        clampView();
                    }
                }

                @Override
                public void touchUp(InputEvent event, float x, float y, int pointer, KeyCode button){
                    if(activePointer == pointer) activePointer = -1;
                }

                @Override
                public boolean scrolled(InputEvent event, float x, float y, float amountX, float amountY){
                    if(moveWindow) return false;
                    zoom(amountY);
                    return true;
                }
            };
        }

        private void setViewWidth(float width){
            view.width = width;
            view.height = width * textureHeight / textureWidth;
        }

        private void zoom(float amount){
            setViewWidth(zoomedWidth(view.width, amount));
        }

        private void clampView(){
            view.position.clamp(0f, 0f, world.unitWidth(), world.unitHeight());
        }

        private void centerOnMainCamera(){
            following = null;
            view.position.set(Core.camera.position);
            clampView();
        }

        private void pickPlayer(){
            var dialog = new BaseDialog("@client.watch.follow");
            playerPicker = dialog;
            Table choices = new Table();
            var search = dialog.cont.field("", filter -> listPlayers(choices, filter, dialog)).growX().padBottom(6f);
            search.get().setMessageText(Core.bundle.get("players.search"));
            search.row();
            dialog.cont.pane(choices).width(320f).maxHeight(340f).growX().row();
            dialog.buttons.button("@client.watch.pin", () -> {
                following = null;
                dialog.hide();
            });
            dialog.addCloseButton();
            dialog.hidden(() -> playerPicker = null);
            listPlayers(choices, "", dialog);
            dialog.show();
        }

        private void listPlayers(Table choices, String filter, BaseDialog dialog){
            choices.clearChildren();
            String query = filter.toLowerCase(Locale.ROOT);
            for(Player other : Groups.player){
                if(!visiblePlayer(other)) continue;
                String name = displayName(other);
                if(!name.toLowerCase(Locale.ROOT).contains(query)) continue;
                choices.button(name, Styles.flatt, () -> {
                    if(visiblePlayer(other)) following = other;
                    dialog.hide();
                }).growX().height(40f).row();
            }
            if(!choices.hasChildren()) choices.add("@players.notfound").pad(10f);
        }

        void capture(){
            if(following != null){
                if(!following.isAdded()) following = null;
                else if(visiblePlayer(following)) view.position.set(following);
            }
            clampView();
            if(buffer == null){
                buffer = new FrameBuffer(textureWidth, textureHeight);
                buffer.getTexture().setFilter(Texture.TextureFilter.linear);
                picture.set(buffer.getTexture());
                picture.flip(false, true);
            }
            renderer.drawWatchView(view, buffer);
        }

        void close(){
            windows.remove(this);
            if(playerPicker != null) playerPicker.hide();
            if(canvas.hasScroll()) Core.scene.setScrollFocus(null);
            remove();
            if(buffer != null){
                buffer.dispose();
                buffer = null;
            }
        }
    }
}
