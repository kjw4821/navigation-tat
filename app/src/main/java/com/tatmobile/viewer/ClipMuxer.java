package com.tatmobile.viewer;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.List;

/** Convert verified AVC access units to a temporary phone-local MP4, with no card writes.
 * Audio and original timestamps are not decoded in this experimental build.
 */
public final class ClipMuxer {
    private ClipMuxer(){}
    public static int convert(BlockSource source,Timeline.Segment segment,File output,
                              TatParser.Progress progress)throws IOException {
        Writer writer=new Writer(output);
        boolean success=false;
        try{
            long done=0;
            for(TatParser.Clip clip:segment.blocks){
                if(progress.cancelled())break;
                final long base=done;
                int before=writer.frames;
                TatParser.readFrames(source,clip,new TatParser.Progress(){
                    public boolean cancelled(){return progress.cancelled();}
                    public void update(long read,long total,int count){
                        progress.update(base+Math.max(0,read-TatParser.CLIP_HEADER),segment.bytes,writer.frames);
                    }
                },writer::accept);
                if(!progress.cancelled()&&writer.frames==before)
                    throw new IOException("영상 블록을 해석할 수 없습니다. 섹터 "+clip.offset/TatParser.SECTOR);
                done+=clip.dataLength;
            }
            if(progress.cancelled())throw new IOException("취소되었습니다.");
            if(writer.frames<2)throw new IOException("재생 가능한 H.264 영상 프레임을 충분히 찾지 못했습니다.");
            writer.finish();
            success=true;
            return writer.frames;
        }catch(RuntimeException e){
            throw new IOException("영상 변환 실패: "+e.getMessage(),e);
        }finally{
            writer.dispose();
            if(!success)output.delete();
        }
    }
    private static final class Writer {
        final File output;
        MediaMuxer muxer;
        byte[] sps,pps;
        int frames,track;
        boolean started;
        Integer videoChannel=null;
        Writer(File out){output=out;}
        void accept(TatParser.Frame frame,byte[] payload)throws IOException{
            List<byte[]> nals=H264.split(payload);
            if(nals.isEmpty())return;
            boolean vcl=false,idr=false;
            for(byte[] nal:nals){
                int kind=H264.type(nal);
                vcl|=kind>=1&&kind<=5;idr|=kind==5;
            }
            // A channel is selected only after a keyframe with parameter sets is found.
            if(videoChannel!=null&&frame.category!=videoChannel)return;
            for(byte[] nal:nals){
                int kind=H264.type(nal);
                if(kind==7)sps=H264.annexB(nal);
                if(kind==8)pps=H264.annexB(nal);
            }
            if(!vcl)return;
            if(!started){
                if(!idr||sps==null||pps==null)return;
                videoChannel=frame.category;
                MediaFormat format=MediaFormat.createVideoFormat("video/avc",1280,720);
                format.setByteBuffer("csd-0",ByteBuffer.wrap(sps));
                format.setByteBuffer("csd-1",ByteBuffer.wrap(pps));
                format.setInteger(MediaFormat.KEY_FRAME_RATE,30);
                muxer=new MediaMuxer(output.getAbsolutePath(),MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                track=muxer.addTrack(format);muxer.start();started=true;
            }
            byte[] sample=H264.sample(nals);
            if(sample.length==0)return;
            MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
            info.set(0,sample.length,frames*1000000L/30L,idr?MediaCodec.BUFFER_FLAG_KEY_FRAME:0);
            muxer.writeSampleData(track,ByteBuffer.wrap(sample),info);
            frames++;
        }
        void finish(){
            if(started){muxer.stop();started=false;}
        }
        void dispose(){
            if(muxer!=null){
                if(started){try{muxer.stop();}catch(Exception ignored){}}
                try{muxer.release();}catch(Exception ignored){}
                muxer=null;started=false;
            }
        }
    }
}
