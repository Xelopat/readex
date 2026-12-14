package ru.readex.reader;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import java.util.Locale;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

/** Rate and pitch use Android's percentage units. Never write system preferences. */
final class SpeechSettings {
    private static final String RATE="rate", PITCH="pitch";
    private static SharedPreferences prefs(Context context){
        return context.getSharedPreferences("read-aloud",Context.MODE_PRIVATE);
    }

    private static int value(Context context,String key){
        int system=Settings.Secure.getInt(context.getContentResolver(),"tts_default_"+key,100);
        return prefs(context).getInt(key,system);
    }

    static void apply(Context context,TextToSpeech speech){
        speech.setSpeechRate(value(context,RATE)/100f);
        speech.setPitch(value(context,PITCH)/100f);
    }

    static boolean selectLanguage(TextToSpeech speech,String language){
        Voice preferred=speech.getDefaultVoice();
        if(language==null||language.isEmpty())return preferred==null||speech.setVoice(preferred)==TextToSpeech.SUCCESS;
        Locale locale=Locale.forLanguageTag(language);
        if(preferred!=null&&preferred.getLocale().getLanguage().equals(locale.getLanguage()))
            return speech.setVoice(preferred)==TextToSpeech.SUCCESS;
        return speech.setLanguage(locale)>=TextToSpeech.LANG_AVAILABLE;
    }

    static android.app.AlertDialog show(ReadingSettingsActivity host,SpeechPreview preview){
        SharedPreferences saved=prefs(host);
        ScrollView scroll=new ScrollView(host);
        LinearLayout form=new LinearLayout(host);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(host.dp(22),host.dp(8),host.dp(22),host.dp(12));
        scroll.addView(form);
        CheckBox defaults=new CheckBox(host);
        defaults.setText(R.string.speech_defaults);
        defaults.setMinHeight(host.dp(48));
        form.addView(defaults);
        SeekBar rate=slider(host,form,R.string.speech_rate,value(host,RATE),300);
        SeekBar pitch=slider(host,form,R.string.speech_pitch,value(host,PITCH),200);
        defaults.setOnCheckedChangeListener((box,system)->{
            rate.setEnabled(!system);
            pitch.setEnabled(!system);
            if(system){
                rate.setProgress(Settings.Secure.getInt(host.getContentResolver(),"tts_default_rate",100)/5);
                pitch.setProgress(Settings.Secure.getInt(host.getContentResolver(),"tts_default_pitch",100)/5);
            }
        });
        defaults.setChecked(!saved.contains(RATE));
        Button listen=new Button(host);
        listen.setText(R.string.speech_preview);
        listen.setAllCaps(false);
        listen.setOnClickListener(v->preview.toggle(listen,
            defaults.isChecked()?Settings.Secure.getInt(host.getContentResolver(),"tts_default_rate",100):rate.getProgress()*5,
            defaults.isChecked()?Settings.Secure.getInt(host.getContentResolver(),"tts_default_pitch",100):pitch.getProgress()*5));
        form.addView(listen);
        Button system=new Button(host,null,android.R.attr.borderlessButtonStyle);
        system.setText(R.string.speech_system);
        system.setAllCaps(false);
        system.setOnClickListener(v->{
            try{host.startActivity(new Intent("com.android.settings.TTS_SETTINGS"));}
            catch(ActivityNotFoundException|SecurityException unavailable){
                Toast.makeText(host,R.string.tts_unavailable,Toast.LENGTH_SHORT).show();
            }
        });
        form.addView(system);
        TextView help=new TextView(host);
        help.setText(R.string.speech_help);
        help.setTextSize(14);
        form.addView(help);
        Runnable resume=ReadAloudService.pauseForSettings();
        return host.dialog().setTitle(R.string.speech_settings).setView(scroll)
            .setOnDismissListener(dialog->{preview.stop();resume.run();})
            .setNegativeButton(R.string.cancel,null)
            .setPositiveButton(R.string.save,(dialog,which)->{
                SharedPreferences.Editor edit=saved.edit();
                if(defaults.isChecked())edit.remove(RATE).remove(PITCH);
                else edit.putInt(RATE,rate.getProgress()*5).putInt(PITCH,pitch.getProgress()*5);
                edit.apply();
                ReadAloudService.settingsChanged();
            }).show();
    }

    private static SeekBar slider(ReadingSettingsActivity host,LinearLayout form,int label,int value,int max){
        TextView title=new TextView(host);
        title.setTextSize(16);
        form.addView(title);
        SeekBar bar=new SeekBar(host);
        bar.setMin(10);
        bar.setMax(max/5);
        bar.setContentDescription(host.getString(label));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar view,int progress,boolean user){
                title.setText(host.getString(label)+"  "+progress*5+"%");
            }
            public void onStartTrackingTouch(SeekBar view){}
            public void onStopTrackingTouch(SeekBar view){}
        });
        bar.setProgress(value/5);
        title.setText(host.getString(label)+"  "+bar.getProgress()*5+"%");
        form.addView(bar,new LinearLayout.LayoutParams(-1,host.dp(48)));
        return bar;
    }
}
