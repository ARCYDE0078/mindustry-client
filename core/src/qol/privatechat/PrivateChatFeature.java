package qol.privatechat;

/**
 * Точка входа окна «Личные сообщения»: кнопка панели модулей, команда {@code !dm}, кнопка в меню.
 * Сам диалог создаётся при первом открытии - до этого ни UI, ни слушателей нет.
 */
public final class PrivateChatFeature{
    private static PrivateChatDialog dialog;

    private PrivateChatFeature(){
    }

    public static void open(){
        if(dialog == null) dialog = new PrivateChatDialog();
        dialog.show();
    }

    public static void toggleWindow(){
        if(dialog != null && dialog.isShown()) dialog.hide();
        else open();
    }
}
