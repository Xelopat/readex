package ru.readex.reader;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.widget.ScrollView;
import android.widget.Toast;

import java.io.IOException;

final class QuoteCard extends IllustratedCard {
    private static final int WIDTH=844;
    private final StaticLayout quote,credit;
    private final int blockHeight;

    private static StaticLayout layout(String text,Typeface font,int size){
        TextPaint paint=new TextPaint(Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(font);
        paint.setTextSize(size);
        return StaticLayout.Builder.obtain(text,0,text.length(),paint,WIDTH)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED)
            .setLineSpacing(0,1.08f).build();
    }

    QuoteCard(Context context,boolean dark,String text,String source){
        super(context,dark);
        credit=source.isEmpty()?null:layout(source,LABEL,36);
        int extra=credit==null?0:credit.getHeight()+62;
        StaticLayout body;
        int size=80;
        do{
            body=layout(text,SERIF,size);
            size-=4;
        }while(body.getHeight()+extra>614&&size>=36);
        quote=body;
        blockHeight=body.getHeight()+extra;
        onChange(this::render);
    }

    boolean fits(){return blockHeight<=614;}

    void render(){
        setContentDescription(quote.getText()+"\n"+(credit==null?"":credit.getText()+". ")+
            designName()+". "+getContext().getString(R.string.year_switch));
        Canvas c=begin();
        int top=140+(614-blockHeight)/2;
        p.setColor(accent);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTypeface(SERIF);
        p.setTextSize(164);
        c.drawText("“",W/2f,top+23,p);
        c.translate((W-WIDTH)/2f,top);
        quote.getPaint().setColor(ink);
        quote.draw(c);
        if(credit!=null){
            c.translate(0,quote.getHeight());
            c.drawRect(WIDTH/2f-45,27,WIDTH/2f+45,30,p);
            c.translate(0,62);
            credit.getPaint().setColor(accent);
            credit.draw(c);
        }
    }

    static void show(Surface host,String text,String source,Runnable done){
        if(text.trim().isEmpty())return;
        if(text.length()+source.length()>99990){
            Toast.makeText(host,R.string.text_selection_long,Toast.LENGTH_SHORT).show();
            return;
        }
        QuoteCard card=text.length()+source.length()>2000?null:
            new QuoteCard(host,host.appearance.dark,text.trim(),source);
        if(card==null||!card.fits()){
            host.dialog().setMessage(R.string.quote_card_long)
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(R.string.quote_card_as_text,(d,i)->{
                    TextActions.share(host,source.isEmpty()?text:text+"\n\n— "+source);
                    done.run();
                }).show();
            return;
        }
        card.render();
        ScrollView scroll=new ScrollView(host);
        scroll.addView(card.preview(host),-1,-2);
        AlertDialog dialog=host.dialog().setView(scroll)
            .setNegativeButton(android.R.string.cancel,null)
            .setPositiveButton(R.string.text_selection_share,null).show();
        dialog.getWindow().setLayout(host.dp(Math.min(384,
            host.getResources().getConfiguration().screenWidthDp-24)),-2);
        dialog.getWindow().getDecorView().setClipToOutline(true);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button->{
            button.setEnabled(false);
            card.setEnabled(false);
            new Thread(()->{
                try{
                    BookShare.Transfer image=BookShare.shareImage(host,card.image(),"pochitay-quote.png");
                    host.runOnUiThread(()->{
                        if(!dialog.isShowing()||host.isFinishing()||host.isDestroyed()){
                            image.discard(host);
                            return;
                        }
                        dialog.dismiss();
                        image.choose(host,R.string.quote_card);
                        done.run();
                    });
                }catch(IOException|SecurityException failure){
                    host.runOnUiThread(()->{
                        if(!dialog.isShowing()||host.isFinishing()||host.isDestroyed())return;
                        button.setEnabled(true);
                        card.setEnabled(true);
                        Toast.makeText(host,R.string.prepare_share_failed,Toast.LENGTH_SHORT).show();
                    });
                }
            },"share-quote").start();
        });
    }
}
