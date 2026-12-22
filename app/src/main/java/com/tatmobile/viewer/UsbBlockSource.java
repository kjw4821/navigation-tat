package com.tatmobile.viewer;

import android.hardware.usb.*;
import android.content.Context;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** USB Mass Storage Bulk-Only Transport (SCSI transparent, LUN 0).
 * The only supported SCSI commands are READ CAPACITY(10) and READ(10).
 * No SCSI write, format, erase or reset commands.
 * An explicitly confirmed forced interface claim is allowed only after checking
 * that Android reports no active removable storage volume.
 */
public final class UsbBlockSource implements BlockSource {
    private final UsbDeviceConnection connection;
    private final UsbInterface iface;
    private final UsbEndpoint in, out;
    private long blocks;
    private int blockSize, tag=1;
    private boolean closed, forcedClaim;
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
    public static final class InterfaceBusyException extends IOException {
        InterfaceBusyException(String message) { super(message); }
    }

    /** null = no reported active removable volume. This is a best-effort OS state check,
     * not a guarantee about every possible vendor driver or in-flight I/O.
     * Conservative: unrelated mounted removable storage also blocks the override.
     */
    public static String forceBlockReason(Context context) {
        try {
            StorageManager storage = (StorageManager)context.getSystemService(Context.STORAGE_SERVICE);
            if(storage==null)return "Android 저장공간 상태를 확인할 수 없습니다.";
            List<StorageVolume> volumes=storage.getStorageVolumes();
            for(StorageVolume v:volumes){
                if(v.isRemovable() && !UsbSafety.canDetachRemovableVolume(v.getState()))
                    return "사용 중인 이동식 저장공간이 있습니다 (상태: "+v.getState()+"). 내 파일에서 마운트 해제 후 다시 시도하세요.";
            }
            return null;
        }catch(Exception e){
            return "Android 저장공간 상태를 확인하지 못했습니다. 직접 점유 해제를 차단합니다.";
        }
    }

    public static String deviceSummary(UsbDevice d){
        UsbInterface f=findInterface(d);
        return String.format(Locale.ROOT,"USB %04X:%04X · %s",
            d.getVendorId(),d.getProductId(),f==null?"지원 인터페이스 없음":"BOT 08/06/50 · IF "+f.getId());
    }
    public boolean usedForcedClaim(){return forcedClaim;}
    public int logicalBlockSize(){return blockSize;}

    public UsbBlockSource(UsbManager manager,UsbDevice device,Context context,
                          boolean allowForce,BooleanSupplier cancelled)throws IOException{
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
        boolean claimed=false;
        try{
            if(cancelled.getAsBoolean())throw new IOException("연결이 취소되었습니다.");
            claimed=connection.claimInterface(iface,false);
            if(!claimed){
                if(!allowForce)
                    throw new InterfaceBusyException("일반 USB 점유 실패 (claimInterface=false). Android가 리더기를 사용 중이거나 직접 접근을 지원하지 않습니다.");
                // Re-check immediately before detaching any kernel driver.
                String blocker=forceBlockReason(context);
                if(!UsbSafety.mayForceClaim(allowForce,blocker==null,cancelled.getAsBoolean()))
                    throw new IOException(blocker!=null?blocker:"직접 연결이 취소되었습니다.");
                claimed=connection.claimInterface(iface,true);
                if(!claimed)
                    throw new IOException("직접 USB 점유도 실패했습니다 (claimInterface=true). Android 또는 리더기에서 접근을 제한할 수 있습니다. 리더기를 분리한 후 재연결하세요.");
                forcedClaim=true;
            }
            if(cancelled.getAsBoolean())throw new IOException("연결이 취소되었습니다.");
        }catch(Exception e){
            try{if(claimed)connection.releaseInterface(iface);}finally{connection.close();}
            if(e instanceof IOException)throw (IOException)e;
            throw new IOException("USB 인터페이스 점유 오류: "+e.getMessage(),e);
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
            throw new IOException((forcedClaim?"직접 USB 점유 성공 / ":"일반 USB 점유 성공 / ")+"카드 용량을 읽지 못했습니다: "+e.getMessage(),e);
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
            throw new IOException("USB BOT 명령 전송 실패 (SCSI 0x"+Integer.toHexString(scsi[0]&255)+")");
        byte[] data=new byte[n]; int p=0;
        while(p<n){
            int count=Math.min(USB_CHUNK,n-p);
            int r=connection.bulkTransfer(in,data,p,count,TIMEOUT);
            if(r!=count)throw new IOException("USB 데이터 응답이 불완전합니다 (요청 "+count+" B / 응답 "+r+" B, SCSI 0x"+Integer.toHexString(scsi[0]&255)+").");
            p+=r;
        }
        byte[] csw=new byte[13];
        if(connection.bulkTransfer(in,csw,13,TIMEOUT)!=13)throw new IOException("USB 상태 응답 누락");
        ByteBuffer check=ByteBuffer.wrap(csw).order(ByteOrder.LITTLE_ENDIAN);
        int signature=check.getInt(), returnedTag=check.getInt(), residue=check.getInt(), responseStatus=check.get()&255;
        if(signature!=0x53425355||returnedTag!=currentTag||residue!=0||responseStatus!=0)
            throw new IOException("USB BOT 읽기 오류 (CSW status="+responseStatus+", residue="+Integer.toUnsignedLong(residue)+").");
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
