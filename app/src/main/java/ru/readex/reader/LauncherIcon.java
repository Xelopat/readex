package ru.readex.reader;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.os.Build;

import java.util.ArrayList;
import java.util.List;

enum LauncherIcon {
    BOOKSHELF("LibraryActivity",R.mipmap.pochitay_bookshelf,R.string.launcher_icon_bookshelf),
    STACK("LauncherStack",R.mipmap.pochitay_stack,R.string.launcher_icon_stack),
    OPEN_BOOK("LauncherOpenBook",R.mipmap.pochitay_open_book,R.string.launcher_icon_open_book);

    private final String entry;
    final int drawable,label;

    LauncherIcon(String entry,int drawable,int label){
        this.entry=entry;
        this.drawable=drawable;
        this.label=label;
    }

    ComponentName component(Context context){
        return new ComponentName(context.getPackageName(),LibraryActivity.class.getPackage().getName()+"."+entry);
    }

    int choose(int shelf,int stack,int book){
        switch(this){
            case STACK:return stack;
            case OPEN_BOOK:return book;
            default:return shelf;
        }
    }

    private static LauncherIcon active;
    static LauncherIcon current(Context context){
        if(active!=null)return active;
        PackageManager manager=context.getPackageManager();
        for(LauncherIcon icon:values()){
            if(manager.getComponentEnabledSetting(icon.component(context))==PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
                return active=icon;
        }
        return active=BOOKSHELF;
    }

    void select(Context context){
        PackageManager manager=context.getPackageManager();
        int flags=PackageManager.DONT_KILL_APP;
        // Android drops pinned shortcuts associated with a disabled launcher alias.
        // Enable the new owner and migrate pins before retiring the previous one.
        ShortcutManager shortcuts=context.getSystemService(ShortcutManager.class);
        List<ShortcutInfo> changesToPins=new ArrayList<>();
        if(shortcuts!=null)for(ShortcutInfo pin:shortcuts.getPinnedShortcuts()){
            if(pin.getId().startsWith("book-")&&!component(context).equals(pin.getActivity()))
                changesToPins.add(new ShortcutInfo.Builder(context,pin.getId())
                    .setActivity(component(context)).build());
        }
        if(!changesToPins.isEmpty()){
            int before=manager.getComponentEnabledSetting(component(context));
            manager.setComponentEnabledSetting(component(context),PackageManager.COMPONENT_ENABLED_STATE_ENABLED,flags);
            try{
                if(!shortcuts.updateShortcuts(changesToPins))throw new IllegalStateException("Shortcut update throttled");
            }catch(RuntimeException failure){
                manager.setComponentEnabledSetting(component(context),before,flags);
                throw failure;
            }
        }
        if(Build.VERSION.SDK_INT>=33){
            List<PackageManager.ComponentEnabledSetting> changes=new ArrayList<>(values().length);
            for(LauncherIcon icon:values()){
                int state=icon==this?PackageManager.COMPONENT_ENABLED_STATE_ENABLED:PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
                changes.add(new PackageManager.ComponentEnabledSetting(icon.component(context),state,flags));
            }
            manager.setComponentEnabledSettings(changes);
        }else{
            // Keep a launcher entry enabled even if the process is interrupted between changes.
            manager.setComponentEnabledSetting(component(context),PackageManager.COMPONENT_ENABLED_STATE_ENABLED,flags);
            for(LauncherIcon icon:values()){
                if(icon!=this)manager.setComponentEnabledSetting(icon.component(context),PackageManager.COMPONENT_ENABLED_STATE_DISABLED,flags);
            }
        }
        active=this;
        if(context instanceof Surface)LaunchScreen.remember((Surface)context);
        ContinueWidget.refresh(context);
    }
}
