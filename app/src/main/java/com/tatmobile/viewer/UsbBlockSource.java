package com.tatmobile.viewer;

import android.hardware.usb.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** USB Mass Storage Bulk-Only Transport (SCSI transparent, LUN 0).
 * The only supported SCSI commands are READ CAPACITY(10) and READ(10).
 * No write, format, erase, reset or force-detach commands.
 */
public final class UsbBlockSource implements BlockSource {
    private final UsbDeviceConnection connection;
    private final UsbInterface iface;
    private final UsbEndpoint in, out;
    private long blocks;
    private int blockSize, tag=1;
    private boolean closed;
    private static final int TIMEOUT=5000, USB_CHUNK=16384, COMMAND_CHUNK=128*1024;

    public static UsbInterface findInterface(UsbDevice device) {
        for (int i=0;i<device.getInterfaceCount();i++) {
            UsbInterface f=device.getInterface(i);
            if(f.getInterfaceClass()==8 && f.getInterfaceSubclass()==6 && f.getInterfaceProtocol()==80) {
                boolean hasIn=false,hasOut=false;
                for(int j=0;j<f.getEndpointCount();j++) {
                    UsbEndpoint e=f.getEndpoint(j);
                    if(e.getType()==UsbConstants.USB_ENDPOINT_XFER_BULK) {
                        hasIn|=e.getDirection()==UsbConstants.USB_DIR_IN;
                        hasOut|=e.getDirection()==UsbConstants.USB_DIR_OUT;
                    }
                }
                if(hasIn&&hasOut)return f;
            }
        }
        return null;
    }
    public UsbBlockSource(UsbManager manager,UsbDevice device)throws IOException{
        iface=findInterface(device);
        if(iface==null)throw new IOException("지원하는 USB 대용량 저장장치(BOT)가 아닙니다.");
        UsbEndpoint ei=null,eo=null;
        for(int j=0;j<iface.getEndpointCount();j++){
            UsbEndpoint e=iface.getEndpoint(j);
            if(e.getType()!=UsbConstants.USB_ENDPOINT_XFER_BULK)continue;
            if(e.getDirection()==UsbConstants.USB_DIR_IN)ei=e; else eo=e;
        }
        in=ei;out=eo;
        connection=manager.openDevice(device);
        if(connection==null)throw new IOException("USB 접근 권한이 없거나 기기 연결이 해제되었습니다.");
        if(!connection.claimInterface(iface,false)){
            connection.close();
            throw new IOException("Android가 리더기를 사용 중이거나 직접 접근이 지원되지 않습니다. 강제로 분리하지 않고 중단합니다.");
        }
        try{
            byte[] cmd=new byte[10];cmd[0]=0x25;
            byte[] cap=command(cmd,8);
            ByteBuffer b=ByteBuffer.wrap(cap).order(ByteOrder.BIG_ENDIAN);
            long last=Integer.toUnsignedLong(b.getInt());blockSize=b.getInt();
            if(last==0xffffffffL || (blockSize!=512&&blockSize!=4096))
                throw new IOException("지원하지 않는 카드 용량/블록 크기입니다.");
            blocks=last+1;
        }catch(Exception e){
            close();
            throw new IOException("카드 용량을 읽지 못했습니다: "+e.getMessage(),e);
        }
    }
    private byte[] command(byte[] scsi,int n)throws IOException{
        if(closed)throw new IOException("USB 연결이 종료되었습니다.");
        // Defense in depth: never send arbitrary commands or a data-out payload.
        if((scsi[0]&255)!=0x25&&(scsi[0]&255)!=0x28)throw new IOException("읽기 명령만 허용합니다.");
        if(n<=0||n>COMMAND_CHUNK)throw new IOException("잘못된 USB 전송 길이");
        int currentTag=tag++;
        ByteBuffer wrapper=ByteBuffer.allocate(31).order(ByteOrder.LITTLE_ENDIAN);
        wrapper.putInt(0x43425355).putInt(currentTag).putInt(n)
            .put((byte)0x80).put((byte)0).put((byte)scsi.length).put(scsi);
        if(connection.bulkTransfer(out,wrapper.array(),31,TIMEOUT)!=31)
            throw new IOException("USB 명령 전송 실패");
        byte[] data=new byte[n]; int p=0;
        while(p<n){
            int count=Math.min(USB_CHUNK,n-p);
            int r=connection.bulkTransfer(in,data,p,count,TIMEOUT);
            if(r!=count)throw new IOException("USB 데이터 응답이 불완전합니다.");
            p+=r;
        }
        byte[] csw=new byte[13];
        if(connection.bulkTransfer(in,csw,13,TIMEOUT)!=13)throw new IOException("USB 상태 응답 누락");
        ByteBuffer check=ByteBuffer.wrap(csw).order(ByteOrder.LITTLE_ENDIAN);
        if(check.getInt()!=0x53425355||check.getInt()!=currentTag||check.getInt()!=0||check.get()!=0)
            throw new IOException("카드 읽기 실패 또는 USB 응답 오류");
        return data;
    }
    @Override public long size(){return blocks*blockSize;}
    @Override public synchronized byte[] read(long offset,int length)throws IOException{
        if(offset<0||length<0||offset>size()||length>size()-offset||length>8*1024*1024)
            throw new IOException("카드 범위를 벗어난 읽기");
        if(length==0)return new byte[0];
        byte[] result=new byte[length];
        long first=offset/blockSize,end=(offset+length+blockSize-1)/blockSize;
        int written=0;
        for(long lba=first;lba<end;){
            int count=(int)Math.min(COMMAND_CHUNK/blockSize,end-lba);
            ByteBuffer cmd=ByteBuffer.allocate(10).order(ByteOrder.BIG_ENDIAN);
            cmd.put((byte)0x28).put((byte)0).putInt((int)lba).put((byte)0)
               .putShort((short)count).put((byte)0);
            byte[] buf=command(cmd.array(),count*blockSize);
            int from=(int)Math.max(0,offset-lba*blockSize);
            int amount=Math.min(buf.length-from,length-written);
            System.arraycopy(buf,from,result,written,amount);
            written+=amount;lba+=count;
        }
        return result;
    }
    @Override public synchronized void close(){
        if(closed)return;closed=true;
        try{connection.releaseInterface(iface);}finally{connection.close();}
    }
}
