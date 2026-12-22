package com.tatmobile.viewer;

import java.util.ArrayList;
import java.util.List;
import java.util.Arrays;
import java.io.ByteArrayOutputStream;

/** Annex B and 4-byte big-endian length-prefixed AVC access units. */
public final class H264 {
    private static int startCode(byte[] a, int p) {
        if (p+3<=a.length && a[p]==0 && a[p+1]==0 && a[p+2]==1) return 3;
        if (p+4<=a.length && a[p]==0 && a[p+1]==0 && a[p+2]==0 && a[p+3]==1) return 4;
        return 0;
    }
    public static List<byte[]> split(byte[] a) {
        List<byte[]> nals=new ArrayList<>();
        int p=0, sc=startCode(a,0);
        if(sc!=0) {
            while(p<a.length) {
                sc=startCode(a,p);
                if(sc==0) return new ArrayList<>();
                int from=p+sc, e=from;
                while(e<a.length && startCode(a,e)==0) e++;
                if(e<=from || !valid(a[from])) return new ArrayList<>();
                nals.add(Arrays.copyOfRange(a,from,e));
                p=e;
            }
        } else {
            while(p+4<=a.length) {
                long len=((long)(a[p]&255)<<24)|((long)(a[p+1]&255)<<16)|
                    ((long)(a[p+2]&255)<<8)|(a[p+3]&255);
                p+=4;
                if(len<=0 || len>a.length-p || !valid(a[p])) return new ArrayList<>();
                nals.add(Arrays.copyOfRange(a,p,p+(int)len)); p+=(int)len;
            }
            if(p!=a.length) return new ArrayList<>();
        }
        return nals;
    }
    private static boolean valid(byte v) {
        int t=v&31; return (v&128)==0 && t>=1 && t<=23;
    }
    public static int type(byte[] nal) { return nal[0]&31; }
    public static byte[] annexB(byte[] nal) {
        byte[] b=new byte[nal.length+4]; b[3]=1;
        System.arraycopy(nal,0,b,4,nal.length); return b;
    }
    public static byte[] sample(List<byte[]> nals){
        ByteArrayOutputStream b=new ByteArrayOutputStream();
        for(byte[] nal:nals){
            if(type(nal)==7 || type(nal)==8) continue;
            byte[] bytes=annexB(nal); b.write(bytes,0,bytes.length);
        }
        return b.toByteArray();
    }
}
