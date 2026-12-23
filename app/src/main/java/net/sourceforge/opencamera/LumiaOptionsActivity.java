/* SPDX-License-Identifier: GPL-3.0-or-later */
package net.sourceforge.opencamera;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;

/** Every catalogue row remains visible, including genuinely unavailable paths. */
@SuppressWarnings("deprecation")
public final class LumiaOptionsActivity extends Activity {
    private int camera;
    private LinearLayout rows;
    private ScrollView scroll;
    private SharedPreferences prefs;
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    @Override public void onCreate(Bundle state){
        super.onCreate(state);prefs=LumiaControls.prefs();camera=state==null?prefs.getInt("lumia_last_camera",0):state.getInt("camera",0);render();
    }
    @Override protected void onSaveInstanceState(Bundle state){super.onSaveInstanceState(state);state.putInt("camera",camera);}
    private TextView text(String value,int size,int color){TextView t=new TextView(this);t.setText(value);t.setTextSize(size);t.setTextColor(color);return t;}
    private Button button(String label,View.OnClickListener listener){Button b=new Button(this);b.setText(label);b.setTextColor(Color.WHITE);b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff006da8));b.setOnClickListener(listener);return b;}
    private void render(){
        int position=scroll==null?0:scroll.getScrollY();
        LinearLayout root=new LinearLayout(this);root.setOrientation(1);root.setPadding(dp(16),dp(12),dp(16),0);root.setBackgroundColor(0xff10151b);
        LinearLayout bar=new LinearLayout(this);bar.setGravity(Gravity.CENTER_VERTICAL);
        Button back=button("‹ Aparat",v->finish());bar.addView(back);TextView title=text("  Aparat Lumia",23,Color.WHITE);bar.addView(title);root.addView(bar);
        TextView hint=text("Opcje znane z Windowsa są zawsze widoczne. Zapisana opcja nie oznacza działającej funkcji — sprawdź opis pod ustawieniem.",14,0xffbac7d5);hint.setPadding(0,dp(12),0,dp(10));root.addView(hint);
        LinearLayout cameras=new LinearLayout(this);
        cameras.addView(button(camera==0?"● Tylny 20 MP":"Tylny 20 MP",v->{camera=0;scroll=null;render();}),new LinearLayout.LayoutParams(0,dp(48),1));
        cameras.addView(button(camera==1?"● Przedni 5 MP":"Przedni 5 MP",v->{camera=1;scroll=null;render();}),new LinearLayout.LayoutParams(0,dp(48),1));root.addView(cameras);
        root.addView(button("Otwórz podgląd: "+(camera==0?"tylny aparat":"przedni aparat"),v->{
            startActivity(new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra("android.intent.extras.CAMERA_FACING",camera));finish();
        }));
        scroll=new ScrollView(this);scroll.setFillViewport(true);rows=new LinearLayout(this);rows.setOrientation(1);scroll.addView(rows);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        String group="";JSONArray list=LumiaControls.features();
        for(int i=0;i<list.length();i++){
            JSONObject f=list.optJSONObject(i);String g=f.optString("group");
            if(!g.equals(group)){group=g;TextView heading=text(g.toUpperCase(java.util.Locale.ROOT),13,0xff68caff);heading.setPadding(0,dp(22),0,dp(8));rows.addView(heading);}
            addRow(f);
        }
        TextView foot=text("Oparty na Open Camera • GPLv3+\nOpcje przygotowane nie są emulowane. Ustawienia stosują się po powrocie do podglądu.",12,0xff92a4b7);foot.setPadding(0,dp(22),0,dp(24));rows.addView(foot);
        LumiaSystemBars.pad(root);
        setContentView(root);scroll.post(()->scroll.scrollTo(0,position));
    }
    private void addRow(JSONObject f){
        String value=LumiaControls.value(camera,f), issue=LumiaControls.unavailable(f,camera,value);
        LinearLayout row=new LinearLayout(this);row.setOrientation(1);row.setPadding(dp(10),dp(12),dp(10),dp(12));row.setBackgroundColor(0xff19222c);
        LinearLayout.LayoutParams margins=new LinearLayout.LayoutParams(-1,-2);margins.bottomMargin=dp(3);rows.addView(row,margins);
        TextView title=text(f.optString("title"),17,Color.WHITE);row.addView(title);
        TextView selected=text(LumiaControls.label(f,value),15,0xff70caff);selected.setPadding(0,dp(4),0,0);row.addView(selected);
        String state=issue==null?"Dostępna ścieżka sterowania — jakość zależy od ROM-u":issue;
        if("device".equals(f.optString("implementation")))state=f.optString("detail");
        TextView status=text(state,12,issue==null?0xff9dd8b0:0xffefc27a);status.setPadding(0,dp(4),0,0);row.addView(status);
        row.setContentDescription(f.optString("id")+": "+f.optString("title"));
        row.setOnClickListener(v->choose(f));
    }
    private void choose(JSONObject f){
        String impl=f.optString("implementation"),name=f.optString("id");
        if("reset".equals(impl)){
            new AlertDialog.Builder(this).setTitle("Przywrócić ustawienia?")
                .setMessage("Zmieni wyłącznie ustawienia tej aplikacji. Zdjęcia i filmy pozostaną na miejscu.")
                .setNegativeButton("Anuluj",null).setPositiveButton("Przywróć",(d,x)->{prefs.edit().clear().apply();LumiaControls.init(this);render();}).show();return;
        }
        if("gallery".equals(impl)){
            try{startActivity(new Intent(Intent.ACTION_VIEW,android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI));}
            catch(Exception error){Toast.makeText(this,"Brak aplikacji galerii",Toast.LENGTH_LONG).show();}return;
        }
        JSONArray options=f.optJSONArray("values");String[] labels=new String[options.length()];int selected=0;
        for(int i=0;i<labels.length;i++){
            JSONObject option=options.optJSONObject(i);String value=option.optString("value");String problem=LumiaControls.unavailable(f,camera,value);
            labels[i]=option.optString("label")+(problem==null?"":"  · nieaktywne");if(value.equals(LumiaControls.value(camera,f)))selected=i;
        }
        String detail=f.optString("detail"), windows=f.optString("windows"); // R20: what the Windows Lumia Camera offers for this option
        final String description=windows.isEmpty()?detail:(detail.isEmpty()?windows:detail+"\n\n"+windows);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(f.optString("title"))
            .setSingleChoiceItems(labels,selected,(d,index)->{
                String value=options.optJSONObject(index).optString("value");
                if("storage".equals(impl)&&"sdcard".equals(value)){d.dismiss();chooseStorage();return;}
                SharedPreferences.Editor e=prefs.edit().putString(LumiaControls.key(camera,name),value);
                if("storage".equals(impl))e.putBoolean(PreferenceKeys.UsingSAFPreferenceKey,false);
                if("pro".equals(name)&&"auto".equals(value)){
                    // Auto must also clear exposure bias left by the native EV slider.
                    // Remove the catalogue override so later native EV changes remain usable.
                    e.remove(LumiaControls.key(camera,"ev"))
                     .putString(PreferenceKeys.ExposurePreferenceKey,"0");
                    e.putString(LumiaControls.key(camera,"iso"),"auto").putString(LumiaControls.key(camera,"shutter"),"0")
                     .putString(LumiaControls.key(camera,"wb"),"auto").putString(LumiaControls.key(camera,"focus"),"auto")
                     .putString(LumiaControls.key(camera,"ae_lock"),"false").putString(LumiaControls.key(camera,"awb_lock"),"false");
                }
                e.apply();LumiaControls.onSelection(camera,f,value);String unavailable=LumiaControls.unavailable(f,camera,value);d.dismiss();render();
                if(unavailable!=null)new AlertDialog.Builder(this).setTitle("Wybór zapisany — funkcja nieaktywna")
                    .setMessage(unavailable+".\n\n"+description+"\n\nAplikacja nie wykona tej funkcji ani nie nada zwykłemu zdjęciu pozornej nazwy tego trybu.")
                    .setPositiveButton("Rozumiem",null).show();
                else Toast.makeText(this,"Ustawienie zapisane; zastosuje się w podglądzie",Toast.LENGTH_SHORT).show();
            }).setNegativeButton("Anuluj",null).create();
        if(!description.isEmpty()){
            TextView hint=text(description,13,0xffc0c8d0);hint.setPadding(dp(24),dp(12),dp(24),dp(12));dialog.setView(hint);
        }
        dialog.show();
    }
    private void chooseStorage(){
        if(!LumiaControls.hasPortableCard()){
            new AlertDialog.Builder(this).setTitle("Karta SD niedostępna jako osobny folder")
                .setMessage("Android nie udostępnia teraz przenośnej karty SD. Karta skonfigurowana jako rozszerzenie pamięci wewnętrznej nie pojawia się jako oddzielny folder.\n\nBieżące miejsce zapisu pozostaje bez zmian. Aplikacja nie formatuje karty ani nie przenosi danych.")
                .setPositiveButton("Rozumiem",null).show();return;
        }
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION|Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        android.os.storage.StorageManager storage=(android.os.storage.StorageManager)getSystemService(STORAGE_SERVICE);
        for(android.os.storage.StorageVolume volume:storage.getStorageVolumes())if(volume.isRemovable()&&volume.getUuid()!=null){
            intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI,DocumentsContract.buildDocumentUri("com.android.externalstorage.documents",volume.getUuid()+":DCIM/LumiaCamera"));break;
        }
        try{startActivityForResult(intent,70);}catch(Exception error){Toast.makeText(this,"Brak systemowego wyboru folderu",Toast.LENGTH_LONG).show();}
    }
    @Override public void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==70&&result==RESULT_OK&&data!=null&&data.getData()!=null){
            Uri uri=data.getData();int flags=data.getFlags()&(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            try{
                getContentResolver().takePersistableUriPermission(uri,flags);
                String place=DocumentsContract.getTreeDocumentId(uri).startsWith("primary:")?"internal":"sdcard";
                prefs.edit().putBoolean(PreferenceKeys.UsingSAFPreferenceKey,true).putString(PreferenceKeys.SaveLocationSAFPreferenceKey,uri.toString())
                    .putString(LumiaControls.key(0,"storage"),place).putString(LumiaControls.key(1,"storage"),place).apply();render();
                Toast.makeText(this,"Folder zapisu wybrany",Toast.LENGTH_LONG).show();
            }catch(SecurityException error){Toast.makeText(this,"Brak uprawnień do wybranego folderu",Toast.LENGTH_LONG).show();}
        }
    }
}
