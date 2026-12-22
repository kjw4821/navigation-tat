package com.tatmobile.viewer;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Experimental parser inferred from the VG-05H TATLib playback routine:
 * a 48-byte clip header and successive 20-byte DC DC DC DC packet headers.
 * It is NOT a complete disk filesystem implementation and is not verified on real media.
 */
public final class TatParser {
    public static final int SECTOR = 512, CLIP_HEADER = 48, FRAME_HEADER = 20;
    public static final long MAX_CLIP_DATA = 100L * 1024 * 1024;
    public static final int MAX_FRAME = 1024 * 1024;
    private static final int CHUNK = 1024 * 1024;

    public interface Progress {
        boolean cancelled();
        void update(long read, long total, int found);
    }
    public interface FrameConsumer {
        void frame(Frame frame, byte[] payload) throws IOException;
    }
    public static final class Clip {
        public final long offset, dataLength;
        public final int kind;
        final long nextSector;
        final byte[] meta;
        Clip(long offset, long length, int kind,byte[] raw,int at) {
            nextSector=le32(raw,at+12);
            meta=java.util.Arrays.copyOfRange(raw,at,at+CLIP_HEADER+FRAME_HEADER);
            this.offset = offset; this.dataLength = length; this.kind = kind;
        }
        public String title() {
            return String.format(Locale.KOREA, "영상 후보 · 섹터 %,d", offset / SECTOR);
        }
        public String detail() {
            return String.format(Locale.KOREA, "%.1f MB · 유형 0x%02X", dataLength / 1048576.0, kind);
        }
    }
    public static final class Frame {
        public final long offset;
        public final int size, channel, type, category;
        public final long metadata1, metadata2;
        Frame(long off, int size, int channel, int type, int category, long m1, long m2) {
            this.offset = off; this.size = size; this.channel = channel; this.type = type;
            this.category = category; this.metadata1 = m1; this.metadata2 = m2;
        }
    }
    static int u8(byte[] a, int p) { return a[p] & 255; }
    static long le32(byte[] a, int p) {
        return (long)u8(a,p) | (long)u8(a,p+1)<<8 | (long)u8(a,p+2)<<16 | (long)u8(a,p+3)<<24;
    }
    static boolean dc(byte[] a, int p) { return le32(a,p)==0xdcdcdcdcL; }
    public static boolean header(byte[] a, int p) {
        return a.length-p>=CLIP_HEADER+FRAME_HEADER &&
            u8(a,p+1)==165 && u8(a,p+2)==165 && u8(a,p+3)==165 && dc(a,p+CLIP_HEADER);
    }
    static long clipLength(byte[] a, int p) { return le32(a,p+40); }
    static boolean plausibleFrame(byte[] a, int p) {
        long n = le32(a,p+8);
        return dc(a,p) && u8(a,p+4)<=5 && u8(a,p+5)<=5 &&
            u8(a,p+6)<=4 && n>0 && n<=MAX_FRAME;
    }
    public static List<Clip> scan(BlockSource source, Progress progress) throws IOException {
        List<Clip> clips = new ArrayList<>();
        long limit = source.size(), pos=0;
        while (pos+CLIP_HEADER+FRAME_HEADER<=limit && !progress.cancelled()) {
            int n = (int)Math.min(CHUNK,limit-pos);
            byte[] bytes = source.read(pos,n);
            long skipTo=pos+n;
            for(int i=0; i+CLIP_HEADER+FRAME_HEADER<=bytes.length; i+=SECTOR) {
                if (progress.cancelled()) break;
                if (!header(bytes,i) || !plausibleFrame(bytes,i+CLIP_HEADER)) continue;
                long len=clipLength(bytes,i), start=pos+i;
                long firstSize=le32(bytes,i+CLIP_HEADER+8);
                if(len<FRAME_HEADER+firstSize || len>MAX_CLIP_DATA ||
                    len>limit-start-CLIP_HEADER) continue;
                // Validate a second consecutive frame boundary when there is room.
                long next=start+CLIP_HEADER+FRAME_HEADER+firstSize;
                if (next+FRAME_HEADER<=start+CLIP_HEADER+len) {
                    byte[] h=source.read(next,FRAME_HEADER);
                    if(!plausibleFrame(h,0)) continue;
                }
                clips.add(new Clip(start,len,u8(bytes,i),bytes,i));
                // Known clip occupies contiguous bytes; jump only over this verified candidate.
                long end=(start+CLIP_HEADER+len+SECTOR-1)/SECTOR*SECTOR;
                if (end>=pos+n) { skipTo=end; break; }
                i=(int)(end-pos)-SECTOR;
            }
            pos=skipTo;
            progress.update(Math.min(pos,limit),limit,clips.size());
        }
        return clips;
    }
    public static int readFrames(BlockSource source, Clip clip, Progress progress,
                                 FrameConsumer consumer) throws IOException {
        long pos=clip.offset+CLIP_HEADER, end=pos+clip.dataLength;
        int count=0;
        if (end>source.size()) throw new IOException("영상 길이가 카드 범위를 벗어났습니다.");
        CachedReader reader=new CachedReader(source);
        while(pos+FRAME_HEADER<=end && !progress.cancelled()) {
            byte[] h=reader.read(pos,FRAME_HEADER);
            if(!plausibleFrame(h,0)) break; // never guess packet boundaries after corruption
            int n=(int)le32(h,8);
            long start=pos+FRAME_HEADER;
            if(n>end-start) break;
            consumer.frame(new Frame(start,n,u8(h,4),u8(h,5),u8(h,6),le32(h,12),le32(h,16)),
                           reader.read(start,n));
            pos=start+n;
            count++;
            if ((count&31)==0) progress.update(pos-clip.offset,end-clip.offset,count);
        }
        progress.update(pos-clip.offset,end-clip.offset,count);
        return count;
    }
    private static final class CachedReader {
        final BlockSource src;
        byte[] cache=new byte[0];
        long base=-1;
        CachedReader(BlockSource src) { this.src=src; }
        byte[] read(long at,int n)throws IOException{
            if (base<0 || at<base || at+n>base+cache.length) {
                base=at/SECTOR*SECTOR;
                int size=(int)Math.min(src.size()-base,Math.max(CHUNK,at-base+n));
                cache=src.read(base,size);
            }
            byte[] result=new byte[n];
            System.arraycopy(cache,(int)(at-base),result,0,n);
            return result;
        }
    }
}
