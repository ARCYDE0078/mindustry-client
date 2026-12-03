package sonkaextras;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Формулы базы данных «при гибели» против значений, посчитанных вручную по UnitComp.destroy / Damage.dynamicExplosion
 * (явные цифры, а не повтор формулы - иначе тест проверял бы сам себя).
 */
public class DbDeathInfoTest{

    @Test
    void crashDamageAndRadius(){
        //hitSize 16 (zenith-класс): 16^0.75 = 8, *2.5 = 20; 16^0.94 = 2^3.76 = 13.55, *1.25 = 16.94
        assertEquals(20f, DbDeathInfo.crashDamage(16f, 1f), 1e-3f);
        assertEquals(16.94f, DbDeathInfo.crashRadius(16f), 0.02f);
        //множитель юнита масштабирует урон линейно, радиус не трогает
        assertEquals(40f, DbDeathInfo.crashDamage(16f, 2f), 1e-3f);
    }

    @Test
    void deathRadiusUsesBoundsAndLegLength(){
        //(hitSize*2 + legLength/1.7)/2 при hitSize 8 и legLength 10 = (16 + 5.882)/2 = 10.941
        assertEquals(10.941f, DbDeathInfo.deathRadius(8f, 10f), 1e-3f);
    }

    @Test
    void emptyCargoDoesNothing(){
        var c = DbDeathInfo.cargo(0f, 0f, 0f, 30);
        assertEquals(2f, c.explosiveness, 1e-4f);
        assertFalse(c.any());
        //нулевое количество у взрывчатого предмета - тоже ничего (взрывоопасность остаётся базовой 2)
        assertFalse(DbDeathInfo.cargo(1.2f, 0.4f, 0f, 0).any());
    }

    @Test
    void blastCompoundCargo(){
        //blast-compound: взрывоопасность 1.2, воспламеняемость 0.4; груз 30:
        //explosiveness = 2 + 1.2*30*1.53 = 57.08; waves = (int)(57.08/11) = 5; perWave = 28.54
        var c = DbDeathInfo.cargo(1.2f, 0.4f, 0f, 30);
        assertEquals(57.08f, c.explosiveness, 1e-3f);
        assertEquals(5, c.waves);
        assertEquals(28.54f, c.perWave, 1e-3f);
        assertEquals(0, c.lightning);
        //воспламеняемость 0.4 <= 1: огненных шаров нет (в движке fire = item.flammability > 1)
        assertEquals(0, c.fireballs);
        //последняя волна: clamp(radius + explosiveness, 0, 50) -> упирается в 50
        assertEquals(50f, DbDeathInfo.lastWaveRadius(c, 10.941f), 1e-4f);
    }

    @Test
    void smallExplosiveStillGivesOneWave(){
        //взрывоопасность чуть выше нуля: explosiveness > 2 -> минимум одна волна, даже если (int)(e/11) == 0
        var c = DbDeathInfo.cargo(0.1f, 0f, 0f, 10);
        assertEquals(1, c.waves);
        assertEquals(1f + 0.1f * 10 * 1.53f / 2f, c.perWave, 1e-3f);
    }

    @Test
    void wavesAreCappedAt25(){
        assertEquals(25, DbDeathInfo.cargo(5f, 0f, 0f, 1000).waves);
    }

    @Test
    void chargeGivesLightning(){
        //surge-alloy: заряд 0.75, груз 20: power = 0.75 * 20^1.11 * 160 = 0.75 * 27.8 * 160
        //20^1.11 = e^(1.11*ln20) = e^(3.3253) = 27.81 -> power = 3337
        var c = DbDeathInfo.cargo(0f, 0f, 0.75f, 20);
        assertEquals(3337f, c.power, 3f);
        //3337/700 = 4.77 -> ceil = 5 молний (цикл i < 4.77 даёт i = 0..4)
        assertEquals(5, c.lightning);
        //3 + 3337^0.35 = 3 + 17.0 = 20.0
        assertEquals(20f, c.lightningDamage, 0.3f);
        assertTrue(c.any());
    }

    @Test
    void lightningCappedAtEight(){
        assertEquals(8, DbDeathInfo.cargo(0f, 0f, 1f, 1000).lightning);
    }

    @Test
    void fireOnlyAboveOneHundredPercent(){
        //spore-pod: воспламеняемость 1.15, груз 40 -> 1.15*40/1.9 = 24.2 -> /4 = 6.05 -> 7 шаров
        var spore = DbDeathInfo.cargo(0f, 1.15f, 0f, 40);
        assertEquals(24.21f, spore.flammability, 0.01f);
        assertEquals(7, spore.fireballs);
        //coal: ровно 1.0 - не больше 1, огня нет (и взрывоопасность 0 -> вообще без эффекта)
        var coal = DbDeathInfo.cargo(0f, 1f, 0f, 40);
        assertEquals(0, coal.fireballs);
        assertFalse(coal.any());
        //потолок 30
        assertEquals(30, DbDeathInfo.cargo(0f, 1.4f, 0f, 10000).fireballs);
    }
}
