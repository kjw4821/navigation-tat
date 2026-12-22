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
    static void timeline()throws Exception{
        byte[] raw=new byte[512*130];
        for(int i=0;i<125;i++){
            int at=(125-i)*512;
            fixture(raw,at);
            write32(raw,at+8,125-i);
            write32(raw,at+12,124-i);
            write32(raw,at+16,1767225540+i); // midnight after 60 seconds
        }
        fixture(raw,127*512);
        List<Timeline.Segment> list=Timeline.build(TatParser.scan(new Memory(raw),progress),progress);
        if(list.size()!=4||!list.get(0).day().equals("2026-01-01")||
            list.get(0).blocks.size()!=5||list.get(1).next!=list.get(0)||
            list.get(2).next!=list.get(1)||list.get(3).start!=0||
            list.get(2).blocks.get(0).offset!=125*512)throw new AssertionError("timeline");
        write32(raw,512+12,125);
        write32(raw,80*512+16,0);
        list=Timeline.build(TatParser.scan(new Memory(raw),progress),progress);
        Set<Long> seen=new HashSet<>();
        for(Timeline.Segment s:list)for(TatParser.Clip c:s.blocks){
            if(!seen.add(c.offset)||s.blocks.size()>60)throw new AssertionError("duplicate");
            if(c.offset==80*512&&(s.start!=0||s.blocks.size()!=1))throw new AssertionError("gap");
        }
        if(seen.size()!=126)throw new AssertionError("lost");
        Arrays.fill(raw,(byte)0);
        for(int i=1;i<=4;i++){
            fixture(raw,i*512);write32(raw,i*512+12,i%4+1);
        }
        list=Timeline.build(TatParser.scan(new Memory(raw),progress),progress);
        if(list.size()!=1||list.get(0).start!=0||list.get(0).next!=null)throw new AssertionError("cycle");
        for(int i=1;i<=4;i++){
            int p=i*512+16;
            write32(raw,p,2026);
            raw[p+2]=12;raw[p+3]=22;raw[p+4]=15;raw[p+5]=30;raw[p+6]=(byte)(i+9);
        }
        list=Timeline.build(TatParser.scan(new Memory(raw),progress),progress);
        if(!list.get(0).day().equals("2026-12-22"))throw new AssertionError("full year");
        System.out.println("PASS: linked blocks, minute and day boundaries, descending time, gap, cycle, unknown");
    }
    public static void main(String[] ignored)throws Exception{
        timeline();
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
