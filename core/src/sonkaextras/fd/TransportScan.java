package sonkaextras.fd;

import arc.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.struct.*;
import arc.util.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.graphics.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.liquid.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.*;

import static mindustry.Vars.*;

/**
 * Трассировка транспорта под курсором: наводишь на ленту, мост, трубу, маршрутизатор - стрелками рисуется, куда уходят
 * предметы или жидкость дальше и откуда они приходят. Порт {@code TransportScan} из клиента fk4b ({@code morj}); обход
 * графа (что куда отдаёт) дословный, только рисование.
 * <p>
 * Отличия {@code sonka:} ключ {@code sonka-transportscan} (по умолчанию выключен, как у fk4b); обход собирает стрелки в
 * список, а рисует отдельный проход - так обход проверяется тестом на настоящих блоках без графики; рисование на
 * {@code drawOver} с возвратом {@code Draw.z}.
 */
public final class TransportScan{
    public static final String key = "sonka-transportscan";

    static final int itemOut = 0, liquidOut = 1, liquidIn = 2, itemIn = 3;
    private static final Color[] colors = {
        Color.valueOf("ffb060"), Color.valueOf("8ec8ff"), Color.valueOf("5ee0c5"), Pal.heal
    };

    private static final Seq<Building> queue = new Seq<>();
    private static final Seq<Building> next = new Seq<>();
    private static final IntSet seen = new IntSet();
    private static final IntMap<Building> parent = new IntMap<>();
    /** Найденные стрелки: по четыре числа (откуда x, y, куда x, y) и вид в {@link #kinds}. */
    static final FloatSeq arrows = new FloatSeq();
    static final IntSeq kinds = new IntSeq();

    private TransportScan(){}

    public static void init(){
        Events.run(Trigger.drawOver, TransportScan::draw);
    }

    public static boolean enabled(){
        return Core.settings.getBool(key, false);
    }

    static void draw(){
        if(!enabled()) return;
        if(ui == null || state.isMenu() || !ui.hudfrag.shown || Core.scene.hasMouse() || Core.scene.hasDialog()) return;

        Tile tile = world.tileWorld(Core.input.mouseWorldX(), Core.input.mouseWorldY());
        Building origin = tile == null ? null : tile.build;
        if(origin == null || !isTransport(origin.block)) return;

        trace(origin);
        float z = Draw.z();
        Draw.z(Layer.overlayUI);
        for(int i = 0; i < kinds.size; i++){
            int p = i * 4;
            Drawf.arrow(arrows.items[p], arrows.items[p + 1], arrows.items[p + 2], arrows.items[p + 3],
                tilesize * 0.65f, 2.2f, colors[kinds.items[i]]);
        }
        boolean liquid = isLiquid(origin.block);
        Drawf.square(origin.x, origin.y, origin.block.size * tilesize / 2f, 0f, liquid ? colors[liquidOut] : colors[itemOut]);
        Draw.reset();
        Draw.z(z);
    }

    /** Обойти граф в обе стороны от блока и собрать стрелки в {@link #arrows}/{@link #kinds}. */
    static void trace(Building origin){
        arrows.clear();
        kinds.clear();
        boolean liquid = isLiquid(origin.block);
        walk(origin, true, liquid);
        walk(origin, false, liquid);
    }

    private static void walk(Building origin, boolean outputs, boolean liquidHint){
        queue.clear();
        seen.clear();
        parent.clear();
        queue.add(origin);
        seen.add(origin.id);
        int head = 0;
        int steps = 0;
        while(head < queue.size && steps++ < 128){
            Building cur = queue.get(head++);
            if(outputs){
                if(cur != origin && !isTransport(cur.block)) continue;
                next.clear();
                collectOutputs(cur, parent.get(cur.id));
                for(int i = 0; i < next.size; i++){
                    Building n = next.get(i);
                    if(n == null || n == cur) continue;
                    arrow(cur, n, isLiquid(cur.block) || (liquidHint && isLiquid(n.block)), true);
                    if(isPipe(n.block) && !seen.contains(n.id)){
                        seen.add(n.id);
                        parent.put(n.id, cur);
                        queue.add(n);
                    }
                }
            }else{
                for(Building n : cur.proximity){
                    if(n == null || seen.contains(n.id)) continue;
                    boolean feeds = sendsTo(n, cur) || pullsFrom(cur, n);
                    if(!feeds) continue;
                    seen.add(n.id);
                    arrow(n, cur, isLiquid(n.block) || isLiquid(cur.block), false);
                    if(isPipe(n.block)) queue.add(n);
                }
                if(cur instanceof ItemBridge.ItemBridgeBuild bridge){
                    for(int i = 0; i < bridge.incoming.size; i++){
                        Building n = world.build(bridge.incoming.get(i));
                        if(n != null && !seen.contains(n.id)){
                            seen.add(n.id);
                            arrow(n, cur, isLiquid(n.block), false);
                            if(isPipe(n.block)) queue.add(n);
                        }
                    }
                }
            }
        }
    }

    private static void collectOutputs(Building build, Building prev){
        Block block = build.block;
        if(build instanceof StackConveyor.StackConveyorBuild stack){
            for(Building other : build.proximity){
                if(stackOutputsTo(stack, other)) add(other);
            }
            return;
        }
        if(block instanceof Conveyor || block instanceof Duct || block instanceof Conduit){
            add(build.front());
            return;
        }
        if(block instanceof Junction || block instanceof DuctJunction || block instanceof LiquidJunction){
            if(prev != null){
                int back = build.relativeTo(prev);
                if(back >= 0) add(build.nearby((back + 2) % 4));
            }else{
                for(int i = 0; i < 4; i++) add(build.nearby(i));
            }
            return;
        }
        if(block instanceof DirectionBridge){
            DirectionBridge.DirectionBridgeBuild bridge = (DirectionBridge.DirectionBridgeBuild)build;
            Building link = bridge.findLink();
            if(link != null) add(link);
            else add(build.front());
            return;
        }
        if(block instanceof ItemBridge){
            ItemBridge.ItemBridgeBuild bridge = (ItemBridge.ItemBridgeBuild)build;
            Building link = world.build(bridge.link);
            if(link != null && ((ItemBridge)block).linkValid(build.tile, link.tile)) add(link);
            else add(build.front());
            return;
        }
        if(block instanceof MassDriver){
            MassDriver.MassDriverBuild driver = (MassDriver.MassDriverBuild)build;
            if(driver.linkValid()) add(world.build(driver.link));
            return;
        }
        if(block instanceof DirectionalUnloader){
            add(build.front());
            return;
        }
        if(block instanceof Sorter || block instanceof OverflowGate || block instanceof OverflowDuct || block instanceof DuctRouter){
            add(build.front());
            add(build.back());
            return;
        }
        if(block instanceof Router || block instanceof LiquidRouter || block instanceof Unloader || block instanceof Drill || block instanceof Pump){
            for(Building other : build.proximity){
                if(other != prev) add(other);
            }
        }
    }

    /**
     * Куда сейчас отдаёт стековый конвейер. У fk4b это {@code StackConveyorBuild.outputsTo} в самом движке; здесь копия
     * логики, чтобы не править StackConveyor ради одной подсказки. {@code stateUnload} там protected - число 2.
     */
    private static boolean stackOutputsTo(StackConveyor.StackConveyorBuild stack, Building other){
        if(other == null || other.team != stack.team) return false;
        if(stack.state != 2) return other == stack.front() && other instanceof StackConveyor.StackConveyorBuild;
        return ((StackConveyor)stack.block).outputRouter
            ? stack.proximity.contains(other, true) && (stack.lastItem == null || stack.canDump(other, stack.lastItem))
            : other == stack.front();
    }

    private static boolean sendsTo(Building from, Building to){
        next.clear();
        collectOutputs(from, null);
        if(next.contains(to)) return true;
        if(from.block instanceof Junction || from.block instanceof DuctJunction || from.block instanceof LiquidJunction){
            return from.relativeTo(to) >= 0;
        }
        return false;
    }

    private static boolean pullsFrom(Building unloader, Building storage){
        return (unloader.block instanceof Unloader || unloader.block instanceof DirectionalUnloader)
            && (storage.block instanceof StorageBlock || storage.block instanceof CoreBlock);
    }

    private static void add(Building build){
        if(build != null && !next.contains(build)) next.add(build);
    }

    private static void arrow(Building from, Building to, boolean liquid, boolean output){
        int kind = liquid ? (output ? liquidOut : liquidIn) : (output ? itemOut : itemIn);
        arrows.add(from.x, from.y, to.x, to.y);
        kinds.add(kind);
    }

    private static boolean isPipe(Block block){
        return isTransport(block) && !(block instanceof Drill) && !(block instanceof Pump);
    }

    static boolean isTransport(Block block){
        return block instanceof Conveyor || block instanceof Duct || block instanceof Router
            || block instanceof Junction || block instanceof ItemBridge || block instanceof Sorter
            || block instanceof OverflowGate || block instanceof OverflowDuct || block instanceof DuctRouter
            || block instanceof StackConveyor || block instanceof MassDriver || block instanceof Unloader
            || block instanceof DirectionalUnloader || block instanceof DirectionBridge
            || block instanceof LiquidBlock || block instanceof Drill || block instanceof DuctJunction;
    }

    private static boolean isLiquid(Block block){
        return block instanceof Conduit || block instanceof LiquidRouter || block instanceof LiquidJunction
            || block instanceof LiquidBridge || block instanceof DirectionLiquidBridge || block instanceof Pump;
    }
}
