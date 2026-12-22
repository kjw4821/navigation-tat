package com.tatmobile.viewer;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.usb.*;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.*;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import android.content.res.ColorStateList;

public final class MainActivity extends Activity {
    private static final String PERMISSION="com.tatmobile.viewer.USB_PERMISSION";
    private static final int OPEN_VIDEO=30, BG=0xff101827, PANEL=0xff192538,
        TEXT=0xffedf2fa, MUTED=0xff9daec4, ACCENT=0xff82e6c5;
    private UsbManager manager;
    private final ExecutorService work=Executors.newSingleThreadExecutor();
    private final AtomicBoolean stop=new AtomicBoolean(false);
    private UsbBlockSource source;
    private UsbDevice activeDevice, pendingDevice;
    private boolean busy=false,destroyed=false;
    private TextView status,label,stats,diagnostics;
    private ProgressBar progress;
    private LinearLayout list;
    private ScrollView scroll;
    private Timeline.Segment playing;
    private List<Timeline.Segment> items;
    private int shown;
    private Button connect,scan,cancel,open,release;
    private VideoView video;
    private MediaController controller;
    private File cacheVideo;
    private int jobId=0;
    private final BroadcastReceiver receiver=new BroadcastReceiver(){
        @Override public void onReceive(Context context,Intent intent){
            String action=intent.getAction();
            UsbDevice d;
            if(Build.VERSION.SDK_INT>=33)d=intent.getParcelableExtra(UsbManager.EXTRA_DEVICE,UsbDevice.class);
            else d=intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
            if(PERMISSION.equals(action)){
                UsbDevice requested=pendingDevice;pendingDevice=null;
                if(requested!=null&&manager.hasPermission(requested)) attach(requested);
                else setStatus("USB 접근 권한이 거부되었습니다.");
            }else if(UsbManager.ACTION_USB_DEVICE_DETACHED.equals(action)&&d!=null&&activeDevice!=null
                &&d.getDeviceId()==activeDevice.getDeviceId()){
                playing=null;stop.set(true);setStatus("리더기 연결 해제됨. 작업을 중단합니다.");
                work.execute(()->{closeSource();runOnUiThread(()->{
                    if(!destroyed){activeDevice=null;busy=false;setButtons();stats.setText("연결된 카드 없음");}
                });});
            }
        }
    };
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        manager=(UsbManager)getSystemService(Context.USB_SERVICE);
        IntentFilter filter=new IntentFilter();
        filter.addAction(PERMISSION);filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        if(Build.VERSION.SDK_INT>=33)registerReceiver(receiver,filter,Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(receiver,filter);
        getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(BG);
        buildUi();setButtons();
    }
    private int dp(float n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private GradientDrawable bg(int color,int radius){
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;
    }
    private TextView text(String value,int size,int color,boolean bold){
        TextView t=new TextView(this);t.setText(value);t.setTextSize(size);t.setTextColor(color);
        if(bold)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        t.setIncludeFontPadding(false);return t;
    }
    private LinearLayout column(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private void space(LinearLayout parent,int h){View v=new View(this);parent.addView(v,new LinearLayout.LayoutParams(1,dp(h)));}
    private Button button(String title,boolean primary){
        Button b=new Button(this);b.setText(title);b.setAllCaps(false);b.setTextSize(13);
        b.setTextColor(primary?BG:TEXT);
        b.setBackgroundTintList(ColorStateList.valueOf(primary?ACCENT:0xff34445b));
        b.setMinHeight(dp(48));return b;
    }
    private void rowButton(LinearLayout row,Button b){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(48),1);
        lp.setMargins(dp(3),0,dp(3),0);row.addView(b,lp);
    }
    private void buildUi(){
        scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setBackgroundColor(BG);
        scroll.setClipToPadding(false);
        if(Build.VERSION.SDK_INT>=35)scroll.setOnApplyWindowInsetsListener((v,insets)->{
            android.graphics.Insets bars=insets.getInsets(android.view.WindowInsets.Type.systemBars());
            v.setPadding(bars.left,bars.top,bars.right,bars.bottom);return insets;
        });
        LinearLayout root=column();root.setPadding(dp(16),dp(15),dp(16),dp(24));scroll.addView(root);
        root.addView(text("TAT Mobile Viewer",25,TEXT,true));
        space(root,5);root.addView(text("VG-05H · v0.3 · 실험용 읽기 전용 뷰어",13,MUTED,false));
        space(root,18);
        LinearLayout panel=column();panel.setPadding(dp(14),dp(14),dp(14),dp(14));panel.setBackground(bg(PANEL,14));
        root.addView(panel,new LinearLayout.LayoutParams(-1,-2));
        stats=text("연결된 카드 없음",16,ACCENT,true);panel.addView(stats);
        space(panel,8);status=text("USB-C 카드 리더기를 연결해 주세요.",13,MUTED,false);panel.addView(status);
        space(panel,6);diagnostics=text("",11,MUTED,false);panel.addView(diagnostics);
        space(panel,8);progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        progress.setMax(1000);progress.setVisibility(View.GONE);panel.addView(progress);
        space(panel,10);
        LinearLayout buttons=new LinearLayout(this);panel.addView(buttons);
        connect=button("리더기 연결",true);scan=button("영상 탐색",false);cancel=button("중단",false);
        rowButton(buttons,connect);rowButton(buttons,scan);rowButton(buttons,cancel);
        connect.setOnClickListener(v->chooseDevice());scan.setOnClickListener(v->scanCard());
        cancel.setOnClickListener(v->{stop.set(true);setStatus("중단 요청 중…");});
        release=button("리더기 연결 해제",false);
        panel.addView(release);
        release.setOnClickListener(v->releaseReader());
        space(root,18);
        label=text("영상 재생",17,TEXT,true);root.addView(label);
        space(root,8);
        FrameLayout player=new FrameLayout(this);player.setBackground(bg(Color.BLACK,12));
        player.setClipToOutline(true);
        video=new VideoView(this);player.addView(video,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        root.addView(player,new LinearLayout.LayoutParams(-1,dp(218)));
        controller=new MediaController(this);controller.setAnchorView(video);video.setMediaController(controller);
        video.setOnPreparedListener(mp->{video.start();controller.show(2500);});
        video.setOnCompletionListener(mp->{
            Timeline.Segment next=playing==null?null:playing.next;
            playing=null;
            if(next!=null&&!busy&&!destroyed&&activeDevice!=null&&!stop.get())playClip(next);
        });
        video.setOnErrorListener((mp,what,extra)->{
            setStatus("이 영상을 재생할 수 없습니다. 코덱/손상 여부를 확인해 주세요 ("+what+"/"+extra+").");
            return true;
        });
        space(root,8);
        open=button("기존 영상 파일 열기 (MP4 등)",false);
        root.addView(open);open.setOnClickListener(v->{
            Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);i.setType("video/*");i.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(i,OPEN_VIDEO);
        });
        space(root,20);
        root.addView(text("녹화 영상",18,TEXT,true));
        space(root,6);
        root.addView(text("블랙박스 시각 추정 · 최신순 · 날짜 미확인 영상은 맨 아래에 표시됩니다.",12,MUTED,false));
        space(root,10);
        list=column();root.addView(list);showEmpty("아직 탐색한 영상이 없습니다.");
        scroll.setOnScrollChangeListener((v,x,y,ox,oy)->{
            if(!busy&&items!=null&&y+scroll.getHeight()+dp(500)>=root.getHeight())appendRows();
        });
        setContentView(scroll);
    }
    private void showEmpty(String s){playing=null;items=null;list.removeAllViews();list.addView(text(s,14,MUTED,false));}
    private void setStatus(String s){if(!destroyed)status.setText(s);}
    private void setButtons(){
        connect.setEnabled(!busy);scan.setEnabled(!busy&&activeDevice!=null);cancel.setEnabled(busy);open.setEnabled(!busy);
        release.setVisibility(activeDevice!=null?View.VISIBLE:View.GONE);release.setEnabled(!busy);
        progress.setVisibility(busy?View.VISIBLE:View.GONE);
        if(busy)getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        for(int i=0;i<list.getChildCount();i++)list.getChildAt(i).setEnabled(!busy);
    }
    private void chooseDevice(){
        ArrayList<UsbDevice> matches=new ArrayList<>();
        for(UsbDevice d:manager.getDeviceList().values())if(UsbBlockSource.findInterface(d)!=null)matches.add(d);
        if(matches.isEmpty()){setStatus("지원하는 리더기를 찾지 못했습니다. USB-C OTG/BOT 카드 리더기를 확인해 주세요.");return;}
        String[] names=new String[matches.size()];
        for(int i=0;i<names.length;i++){
            UsbDevice d=matches.get(i);
            names[i]=(d.getProductName()==null?"USB 카드 리더기":d.getProductName())
                +" · "+String.format(Locale.ROOT,"%04X:%04X",d.getVendorId(),d.getProductId());
        }
        new AlertDialog.Builder(this).setTitle("영상이 담긴 리더기를 선택하세요")
            .setItems(names,(dialog,index)->request(matches.get(index))).setNegativeButton("취소",null).show();
    }
    private void request(UsbDevice d){
        if(manager.hasPermission(d)){attach(d);return;}
        pendingDevice=d;
        Intent i=new Intent(PERMISSION).setPackage(getPackageName());
        PendingIntent pi=PendingIntent.getBroadcast(this,0,i,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        manager.requestPermission(d,pi);
    }
    private void begin(String message){
        stop.set(false);busy=true;progress.setProgress(0);setStatus(message);setButtons();jobId++;
    }
    private void end(int id,String message){
        if(destroyed||jobId!=id)return;busy=false;setStatus(message);setButtons();
    }
    private TatParser.Progress callback(int id,boolean scanning){
        return new TatParser.Progress(){
            public boolean cancelled(){return stop.get()||Thread.currentThread().isInterrupted();}
            public void update(long sofar,long total,int num){
                final int value=total>0?(int)Math.min(1000,sofar*1000/total):0;
                runOnUiThread(()->{
                    if(destroyed||jobId!=id||!busy)return;
                    progress.setProgress(value);
                    setStatus((stop.get()?"중단 요청 중 · ":scanning?"탐색 중 · ":"영상 준비 중 · ")
                        +(value/10)+"% · "+num+(scanning?"개 후보":"개 프레임"));
                });
            }
        };
    }
    private void attach(UsbDevice d){attach(d,false);}

    private void attach(UsbDevice d,boolean allowForce){
        if(busy||destroyed)return;
        if(!manager.hasPermission(d)){setStatus("USB 접근 권한이 없거나 리더기가 분리되었습니다.");return;}
        activeDevice=null;
        begin(allowForce?"직접 접근으로 USB 연결을 재시도하는 중…":"USB 리더기에서 카드 용량을 확인하는 중…");
        final int id=jobId;
        diagnostics.setText(UsbBlockSource.deviceSummary(d)+" · "+(allowForce?"직접 접근 시도":"일반 연결"));
        showEmpty("연결이 완료되면 영상 탐색을 시작하세요.");
        work.execute(()->{
            closeSource();
            try{
                source=new UsbBlockSource(manager,d,getApplicationContext(),allowForce,stop::get);
                if(stop.get())throw new java.io.IOException("취소되었습니다.");
                long size=source.size();
                boolean usedForce=source.usedForcedClaim();
                int block=source.logicalBlockSize();
                runOnUiThread(()->{
                    if(destroyed||jobId!=id)return;
                    activeDevice=d;
                    stats.setText(String.format(Locale.KOREA,"카드 연결됨 · %.2f GB",size/1000000000.0));
                    diagnostics.setText(UsbBlockSource.deviceSummary(d)+" · "+(usedForce?"직접 접근":"일반 연결")+" · "+block+" B/섹터");
                    end(id,"읽기 전용 연결 성공. 영상 탐색을 눌러 주세요.");
                });
            }catch(Exception e){
                closeSource();
                runOnUiThread(()->{
                    if(destroyed||jobId!=id)return;
                    activeDevice=null;stats.setText("연결에 실패했습니다.");
                    end(id,message(e));
                    if(!allowForce && e instanceof UsbBlockSource.InterfaceBusyException && !stop.get())
                        showDirectRetry(d);
                });
            }
        });
    }

    private void showDirectRetry(UsbDevice d){
        if(busy||destroyed)return;
        String blocker=UsbBlockSource.forceBlockReason(this);
        if(blocker!=null){
            new AlertDialog.Builder(this).setTitle("직접 연결을 진행할 수 없습니다")
                .setMessage(blocker+"\n\n마운트 해제 후 리더기를 뽑지 말고 다시 연결 버튼을 눌러 주세요. 포맷하지 마세요.")
                .setPositiveButton("확인",null).show();
            return;
        }
        LinearLayout body=column();body.setPadding(dp(20),dp(8),dp(20),0);
        TextView warning=text("일반 연결이 실패했습니다. 직접 접근은 기존 Android USB 드라이버를 분리할 수 있습니다. 카드가 마운트되어 있거나 다른 앱이 쓰는 중이면 진행하지 마세요. 휴대폰에서 보고된 상태만 검사하므로 데이터 안전을 보장하지 못합니다.\n\n중요한 원본은 사용하지 말고 백업한 테스트용 카드로만 시도하세요.",14,TEXT,false);
        body.addView(warning);space(body,10);
        CheckBox confirmed=new CheckBox(this);
        confirmed.setText("백업한 테스트용 카드이며 마운트/파일 사용을 중단했습니다.");
        body.addView(confirmed);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("읽기 전용 직접 접근")
            .setView(body).setNegativeButton("취소",null)
            .setPositiveButton("직접 연결",(dlg,which)->{
                if(confirmed.isChecked())attach(d,true);
            }).create();
        dialog.setOnShowListener(ignored->{
            Button positive=dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            positive.setEnabled(false);
            confirmed.setOnCheckedChangeListener((button,checked)->positive.setEnabled(checked));
        });
        dialog.show();
    }

    private void releaseReader(){
        if(busy||activeDevice==null||destroyed)return;
        begin("USB 리더기 점유를 해제하는 중…");
        final int id=jobId;
        work.execute(()->{
            closeSource();
            runOnUiThread(()->{
                if(destroyed||jobId!=id)return;
                activeDevice=null;stats.setText("연결된 카드 없음");diagnostics.setText("");
                showEmpty("연결 해제됨");
                end(id,"앱의 읽기 연결을 해제했습니다. 일반 저장장치로 사용하려면 리더기를 분리 후 다시 연결하세요.");
            });
        });
    }
    private void scanCard(){
        if(busy||activeDevice==null)return;
        begin("TAT 영상 후보 탐색 시작…");showEmpty("카드의 물리 영역을 탐색 중입니다.");
        final int id=jobId;
        work.execute(()->{
            try{
                if(source==null)throw new java.io.IOException("카드 연결이 없습니다.");
                TatParser.Progress task=callback(id,true);
                List<TatParser.Clip> blocks=TatParser.scan(source,task);
                List<Timeline.Segment> clips=Timeline.build(blocks,task);
                runOnUiThread(()->{
                    if(destroyed||jobId!=id)return;
                    displayClips(clips);
                    end(id,(stop.get()?"중단됨 · ":"탐색 완료 · ")+clips.size()+"개 영상 · "+blocks.size()+"블록"
                        +(clips.isEmpty()?" (TAT 구조가 다르거나 해당 구역에 후보가 없을 수 있습니다.)":""));
                });
            }catch(Exception e){failConnection(id,e);}
        });
    }
    private void displayClips(List<Timeline.Segment> clips){
        list.removeAllViews();
        if(clips.isEmpty()){showEmpty("영상 후보 없음. 카드 포맷을 변경하지 마세요.");return;}
        items=clips;shown=0;appendRows();
    }
    private void appendRows(){
        int until=Math.min(shown+60,items.size());
        while(shown<until){
            Timeline.Segment clip=items.get(shown);
            if(shown==0||!clip.day().equals(items.get(shown-1).day())){
                TextView day=text(clip.day(),15,ACCENT,true);
                day.setPadding(0,dp(14),0,dp(9));list.addView(day);
            }
            shown++;
            LinearLayout row=column();row.setPadding(dp(14),dp(12),dp(14),dp(12));row.setBackground(bg(PANEL,10));
            row.addView(text("▶  "+clip.title(),15,TEXT,true));space(row,5);row.addView(text(clip.detail(),12,MUTED,false));
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(7);list.addView(row,lp);
            row.setOnClickListener(v->playClip(clip));
        }
    }
    private void playClip(Timeline.Segment clip){
        if(busy||activeDevice==null)return;
        playing=null;video.stopPlayback();controller.hide();clearCache();
        label.setText(clip.day()+" · "+clip.title());
        scroll.smoothScrollTo(0,Math.max(0,label.getTop()-dp(12)));
        begin("영상 H.264 프레임을 휴대폰 캐시에 변환 중…");
        final int id=jobId;
        File local=new File(getCacheDir(),"tat-"+clip.blocks.get(0).offset+".mp4");
        work.execute(()->{
            try{
                if(source==null)throw new java.io.IOException("카드 연결이 없습니다.");
                int n=ClipMuxer.convert(source,clip,local,callback(id,false));
                runOnUiThread(()->{
                    if(destroyed||jobId!=id){local.delete();return;}
                    cacheVideo=local;playing=clip;video.setVideoURI(Uri.fromFile(local));
                    end(id,n+" 프레임 · 무음 / 30fps 가정 재생");
                    video.requestFocus();controller.show(2500);
                });
            }catch(Exception e){
                local.delete();
                runOnUiThread(()->end(id,message(e)));
            }
        });
    }
    private void failConnection(int id,Exception e){
        closeSource();
        runOnUiThread(()->{
            activeDevice=null;stats.setText("연결 종료 · 다시 연결하세요");
            showEmpty("읽기 오류로 탐색이 중단되었습니다.");end(id,message(e));
        });
    }
    private String message(Exception e){return e.getMessage()==null?e.getClass().getSimpleName():e.getMessage();}
    private void closeSource(){
        if(source!=null){source.close();source=null;}
    }
    private void clearCache(){if(cacheVideo!=null){cacheVideo.delete();cacheVideo=null;}}
    @Override protected void onActivityResult(int req,int result,Intent data){
        super.onActivityResult(req,result,data);
        if(req==OPEN_VIDEO&&result==RESULT_OK&&data!=null&&data.getData()!=null){
            playing=null;video.stopPlayback();clearCache();label.setText("선택한 영상 파일");video.setVideoURI(data.getData());
        }
    }
    @Override protected void onDestroy(){
        destroyed=true;stop.set(true);jobId++;
        video.stopPlayback();clearCache();
        try{unregisterReceiver(receiver);}catch(Exception ignored){}
        work.execute(()->closeSource());work.shutdown();
        super.onDestroy();
    }
}
