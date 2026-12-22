package com.tatmobile.viewer;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import com.tatmobile.viewer.TatParser.Clip;
import static com.tatmobile.viewer.TatParser.*;

/** Follow only scanned, validated sector targets. Never substitute physical order. */
final class Timeline {
    static final DateTimeFormatter CLOCK=DateTimeFormatter.ofPattern("HH:mm:ss",Locale.ROOT);
    static final class Segment {
        final List<Clip> blocks=new ArrayList<>();
        final long start;
        long bytes;
        Segment next;
        Segment(long t){start=t;}
        String day(){return start==0?"날짜 미확인":local(start).toLocalDate().toString();}
        String title(){
            if(start==0)return "섹터 "+blocks.get(0).offset/SECTOR;
            return CLOCK.format(local(start))+" – "+CLOCK.format(local(start+blocks.size()));
        }
        String detail(){
            return String.format(Locale.KOREA,"약 %d초 · %.1f MiB · %d블록",blocks.size(),bytes/1048576.0,blocks.size());
        }
    }
    // UTC here is only a neutral arithmetic axis, never a phone zone conversion.
    static LocalDateTime local(long t){return LocalDateTime.ofEpochSecond(t,0,ZoneOffset.UTC);}
    static long calendar(int y,int m,int d,int h,int i,int s){
        if(y<2000||y>2099||m<1||m>12||d<1||d>31||h>23||i>59||s>59)return 0;
        try{return LocalDateTime.of(y,m,d,h,i,s).toEpochSecond(ZoneOffset.UTC);}
        catch(DateTimeException e){return 0;}
    }
    static int bcd(int n){return n%16>9||n/16>9?255:n/16*10+n%16;}
    static int word(byte[] a,int p){return u8(a,p)+256*u8(a,p+1);}
    static long decode(byte[] a,int p,int mode){
        if(mode==0){
            int[] v=new int[14];int n=0;
            for(int j=p;j<40&&n<14;j++){
                int c=u8(a,j);
                if(c>=48&&c<=57)v[n++]=c-48;
                else if(n==0||" -_./:T".indexOf(c)<0)return 0;
            }
            if(n!=14||v[0]!=2||v[1]!=0)return 0;
            return calendar(2000+10*v[2]+v[3],10*v[4]+v[5],10*v[6]+v[7],10*v[8]+v[9],10*v[10]+v[11],10*v[12]+v[13]);
        }
        if(mode==1||mode==2){
            // A 16-bit year (e.g. EA 07) also looks like a short year 07 at p+1.
            if(mode==2&&p>16&&word(a,p-1)>=2000&&word(a,p-1)<=2099)return 0;
            int q=p+(mode==1?2:1);
            return calendar(mode==1?word(a,p):2000+u8(a,p),u8(a,q),u8(a,q+1),u8(a,q+2),u8(a,q+3),u8(a,q+4));
        }
        if(mode==3)return calendar(2000+bcd(u8(a,p)),bcd(u8(a,p+1)),bcd(u8(a,p+2)),bcd(u8(a,p+3)),bcd(u8(a,p+4)),bcd(u8(a,p+5)));
        if(mode==4)return calendar(word(a,p),word(a,p+2),word(a,p+6),word(a,p+8),word(a,p+10),word(a,p+12));
        long t=le32(a,p);
        return t>=946684800L&&t<4102444800L?t:0;
    }
    static class Node {
        final Clip clip;
        Node next;
        int parents;
        boolean used;
        long time;
        Node(Clip c){clip=c;}
    }
    // Require at least two corroborating +1 second edges, reject conflicting ties.
    static void infer(List<Node> nodes,TatParser.Progress progress){
        List<Node> sample=new ArrayList<>();
        for(Node n:nodes)if(n.next!=null&&n.next.parents==1&&sample.size()<512)sample.add(n);
        if(sample.size()<2)return;
        int best=0,mode=-1,pos=-1;
        boolean ambiguous=false;
        int[] width={14,7,6,6,14,4};
        for(int m=0;m<width.length;m++)for(int p=4;p<=64;p++){
            if(progress.cancelled())return;
            if(!(p>=16&&p+width[m]<=40 || m==5&&(p==4||p==44||p==60||p==64)))continue;
            int score=0;boolean differs=false;
            for(Node n:sample){
                long t=decode(n.clip.meta,p,m);
                if(t>0&&decode(n.next.clip.meta,p,m)==t+1){
                    score++;
                    if(mode>=0&&decode(n.clip.meta,pos,mode)!=t)differs=true;
                }
            }
            if(score>best){best=score;mode=m;pos=p;ambiguous=false;}
            else if(score==best&&differs)ambiguous=true;
        }
        if(ambiguous||best<2||best*2<sample.size())return;
        for(Node n:nodes)n.time=decode(n.clip.meta,pos,mode);
    }
    static List<Segment> build(List<Clip> clips,TatParser.Progress progress){
        List<Node> nodes=new ArrayList<>();
        Map<Long,Node> index=new HashMap<>();
        for(Clip c:clips){Node n=new Node(c);nodes.add(n);index.put(c.offset/SECTOR,n);}
        for(Node n:nodes){
            Node b=index.get(n.clip.nextSector);
            if(b!=null&&n.clip.nextSector!=0&&b!=n&&b.clip.kind==n.clip.kind){
                n.next=b;b.parents++;
            }
        }
        infer(nodes,progress);
        for(Node n:nodes){
            Node b=n.next;
            if(b!=null&&(b.parents!=1||(n.time!=0||b.time!=0)&&b.time!=n.time+1))n.next=null;
        }
        for(Node n:nodes)n.parents=0;
        for(Node n:nodes)if(n.next!=null)n.next.parents++;
        List<Segment> out=new ArrayList<>();
        for(int pass=0;pass<2;pass++)for(Node root:nodes){
            if(root.used||pass==0&&root.parents!=0)continue;
            Segment s=null;
            for(Node n=root;n!=null&&!n.used;n=n.next){
                n.used=true;
                if(s==null||s.blocks.size()>=60||s.bytes+n.clip.dataLength>MAX_CLIP_DATA||
                    s.start/86400!=n.time/86400){
                    Segment part=new Segment(n.time);
                    if(s!=null)s.next=part;
                    out.add(part);s=part;
                }
                s.blocks.add(n.clip);s.bytes+=n.clip.dataLength;
            }
        }
        out.sort((a,b)->Long.compare(b.start,a.start));
        return out;
    }
}
