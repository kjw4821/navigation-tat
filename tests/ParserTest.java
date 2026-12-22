package com.tatmobile.viewer;

import java.io.IOException;
import java.util.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public final class ParserTest {
    static class Memory implements BlockSource {
        byte[] b;
        Memory(byte[] b){this.b=b;}
        public long size(){return b.length;}
        public byte[] read(long pos,int length)throws IOException{
            if(pos<0||length<0||pos+length>b.length)throw new IOException("out of bounds");
            return Arrays.copyOfRange(b,(int)pos,(int)pos+length);
        }
        public void close(){}
    }
    static final TatParser.Progress progress=new TatParser.Progress(){
        public boolean cancelled(){return false;}
        public void update(long a,long b,int c){}
    };
    static void write32(byte[] a,int i,int v){ByteBuffer.wrap(a,i,4).order(ByteOrder.LITTLE_ENDIAN).putInt(v);}
    static int frame(byte[] a,int i,byte[] payload){
        write32(a,i,0xdcdcdcdc);write32(a,i+8,payload.length);
        System.arraycopy(payload,0,a,i+20,payload.length);return i+20+payload.length;
    }
    static void fixture(byte[] a,int off){
        write32(a,off,0xa5a5a501);
        int i=off+48;
        i=frame(a,i,new byte[]{0,0,0,1,0x67,0x64,0,0,0,1,0x68,0x01});
        i=frame(a,i,new byte[]{0,0,0,1,0x65,0x44});
        i=frame(a,i,new byte[]{0,0,1,0x41,0x11});
        write32(a,off+40,i-off-48);
    }
    public static void main(String[] ignored)throws Exception{
        byte[] image=new byte[3*1024*1024];
        fixture(image,512);
        fixture(image,1024*1024-512); // the last sector of a scan chunk
        fixture(image,2*1024*1024);
        fixture(image,4*512);
        write32(image,4*512+40,Integer.MAX_VALUE); // invalid header length, reject
        fixture(image,8*512);
        image[8*512+48+20+12]=0; // invalid second frame marker
        List<TatParser.Clip> clips=TatParser.scan(new Memory(image),progress);
        if(clips.size()!=3)throw new AssertionError("clips="+clips.size());
        int n=TatParser.readFrames(new Memory(image),clips.get(0),progress,(frame,data)->{
            if(H264.split(data).isEmpty())throw new AssertionError("H264 packet lost");
        });
        if(n!=3)throw new AssertionError("frames="+n);
        if(H264.split(new byte[]{0,0,0,2,0x65,0x01}).size()!=1)throw new AssertionError("AVCC");
        if(!H264.split(new byte[]{0,0,0,12,0x65,1}).isEmpty())throw new AssertionError("bad AVCC accepted");
        if(!H264.split(new byte[]{0,0,1,(byte)0xff}).isEmpty())throw new AssertionError("bad NAL accepted");
        List<TatParser.Clip> cancelled=TatParser.scan(new Memory(image),new TatParser.Progress(){
            public boolean cancelled(){return true;}
            public void update(long a,long b,int c){}
        });
        if(!cancelled.isEmpty())throw new AssertionError("cancel ignored");
        for(String state:new String[]{"unmounted","removed","nofs","unmountable"}){
            if(!UsbSafety.canDetachRemovableVolume(state))throw new AssertionError("safe state blocked: "+state);
        }
        for(String state:new String[]{"mounted","mounted_ro","checking","ejecting","shared","bad_removal","unknown","future_state",null}){
            if(UsbSafety.canDetachRemovableVolume(state))throw new AssertionError("unsafe state allowed: "+state);
        }
        for(int mask=0;mask<8;mask++){
            boolean confirmed=(mask&1)!=0, statePassed=(mask&2)!=0, stopped=(mask&4)!=0;
            if(UsbSafety.mayForceClaim(confirmed,statePassed,stopped)!=(mask==3))
                throw new AssertionError("unsafe force-claim condition: "+mask);
        }
        System.out.println("PASS: USB force claim requires confirmation, safe reported state and no cancellation.");
        System.out.println("PASS: 3 synthetic clip headers, frame boundaries, invalid records, H264 Annex B / AVCC, cancellation.");
    }
}
