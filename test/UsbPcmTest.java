package studio.piano.cam;
import java.util.Arrays;
public class UsbPcmTest {
    static int get(byte[] a,int f){
        return (a[4*f]&255)|(a[4*f+1]<<8);
    }
    public static void main(String[] args){
        for(int offset=0;offset<10;offset++){
            UsbPcm usb=new UsbPcm();
            byte[] original=new byte[441*4*100];
            for(int i=0;i<44100;i++){
                int s=(int)(15000*Math.sin(2*Math.PI*185*i/44100));
                for(int ch=0;ch<2;ch++){
                    original[4*i+2*ch]=(byte)s;
                    original[4*i+2*ch+1]=(byte)(s>>8);
                    s=-s;
                }
            }
            int pos=0,out=0,peak=0;
            boolean[] missing=new boolean[44100];
            for(int b=0;b<100;b++){
                byte[] payload=new byte[441*4];
                int n=0;
                int[] sizes=new int[10];
                for(int k=0;k<10;k++){
                    int size=k==offset?45:44;
                    if(k==offset && b>=50 && b<58)Arrays.fill(missing,pos,pos+size,true);
                    else{
                        sizes[k]=size;
                        System.arraycopy(original,pos*4,payload,n*4,size*4);
                        n+=size;
                    }
                    pos+=size;
                }
                int bytes=usb.accept(payload,sizes);
                for(int i=0;i<bytes/4;i++,out++){
                    if(!missing[out])for(int j=0;j<4;j++)
                        if(usb.output[i*4+j]!=original[out*4+j])throw new AssertionError("Changed good sample");
                    if(i>0)peak=Math.max(peak,Math.abs(get(usb.output,i)-get(usb.output,i-1)));
                }
            }
            if(out!=99*441 || usb.repaired!=8 || peak>1500)throw new AssertionError(out+" "+usb.repaired+" "+peak);
        }
        System.out.println("Passed all 10 packet alignments");
    }
}
