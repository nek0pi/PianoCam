package studio.piano.cam;

// Full-speed 44.1 kHz stereo. Keep one short block for lookahead so a missing
// packet can be bridged from both sides. Never alter a complete packet.
final class UsbPcm {
    static final int SIDE=160, ORDER=20;
    final byte[] data=new byte[16384];
    final int[] holes=new int[64], lengths=new int[64];
    final byte[] output=new byte[8192];
    int count=SIDE,pending,gaps,shortRun;
    volatile int repaired,empty;
    int blocks,frames;
    final double[] history=new double[SIDE+48],r=new double[ORDER+1],
        a=new double[ORDER+1],old=new double[ORDER+1],left=new double[48],right=new double[48];
    int sample(int frame,int ch){
        int p=frame*4+ch*2;
        return (data[p]&255)|(data[p+1]<<8);
    }
    // Autocorrelation LPC with regularization and bounded reflection coefficients.
    void predict(int start,int step,int ch,int n,double[] out){
        double peak=1;
        for(int j=0;j<SIDE;j++){
            double s=sample(start+(SIDE-1-j)*step,ch);
            history[j]=s;peak=Math.max(peak,Math.abs(s));
        }
        for(int k=0;k<=ORDER;k++){
            double sum=0;
            for(int j=k;j<SIDE;j++)sum+=history[j]*history[j-k];
            r[k]=sum;
        }
        double error=r[0]*1.00001+1;
        for(int k=1;k<=ORDER;k++){
            double v=r[k];
            for(int j=1;j<k;j++)v-=a[j]*r[k-j];
            double h=Math.max(-.9999,Math.min(.9999,v/error));
            System.arraycopy(a,0,old,0,k);
            for(int j=1;j<k;j++)a[j]=old[j]-h*old[k-j];
            a[k]=h;error*=1-h*h;
        }
        for(int j=0;j<n;j++){
            double s=0;
            for(int k=1;k<=ORDER;k++)s+=a[k]*history[SIDE+j-k];
            history[SIDE+j]=out[j]=Math.max(-peak,Math.min(peak,s));
        }
    }
    void bridge(int pos,int n){
        for(int ch=0;ch<2;ch++){
            predict(pos-1,-1,ch,n,left);
            predict(pos+n,1,ch,n,right);
            for(int j=0;j<n;j++){
                double t=(j+1.0)/(n+1);t=t*t*(3-2*t);
                int s=(int)Math.round(left[j]*(1-t)+right[n-j-1]*t);
                int p=(pos+j)*4+ch*2;
                data[p]=(byte)s;data[p+1]=(byte)(s>>8);
            }
        }
        repaired++;
    }
    void hole(int n){
        holes[gaps]=count;lengths[gaps++]=n;
        java.util.Arrays.fill(data,count*4,(count+n)*4,(byte)0);
        count+=n;shortRun=0;
    }
    boolean jump(byte[] src,int off){
        // Also handle controllers that omit a packet without an empty descriptor.
        for(int ch=0;ch<2;ch++){
            int p=off+ch*2;
            int next=(src[p]&255)|(src[p+1]<<8);
            int prev=sample(count-1,ch);
            int slope=0;
            for(int j=1;j<=12;j++)slope+=Math.abs(sample(count-j,ch)-sample(count-j-1,ch));
            if(Math.abs(next-prev)>Math.max(48,slope/2))return true;
        }
        return false;
    }
    int accept(byte[] src,int[] sizes){
        int off=0,original=count;
        for(int n:sizes){
            if(n==0){
                empty++;
                hole(shortRun>=9?45:44);
                continue;
            }
            if(n==44 && shortRun==9 && jump(src,off))hole(45);
            System.arraycopy(src,off,data,count*4,n*4);
            off+=n*4;count+=n;
            shortRun=n==44?shortRun+1:0;
        }
        frames+=off/4;blocks++;
        int next=count-original;
        int keep=0;
        for(int j=0;j<gaps;j++){
            if(holes[j]<original)bridge(holes[j],lengths[j]);
            else {holes[keep]=holes[j]-pending;lengths[keep++]=lengths[j];}
        }
        gaps=keep;
        int bytes=pending*4;
        System.arraycopy(data,SIDE*4,output,0,bytes);
        count-=pending;
        System.arraycopy(data,bytes,data,0,count*4);
        pending=next;
        return bytes;
    }
}
