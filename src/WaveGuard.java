package studio.piano.cam;

import java.util.Arrays;
import java.util.function.Consumer;

// The P-125 captures showed trains of 7-9 steps exactly 396 frames apart.
// Inspect PCM independently of how the USB host groups or labels its packets.
final class WaveGuard {
    static final int STEP=396, LOST=45, PAD=12, N=LOST+2*PAD, P=32;
    static final int HISTORY=360, AHEAD=STEP*10, CHUNK=1024;
    final byte[] raw=new byte[(HISTORY+AHEAD+CHUNK)*4];
    final int[] strength=new int[raw.length/4];
    final double[][] matrix=new double[N][N];
    final double[] rhs=new double[N], filter=new double[P+1], corr=new double[P+1];
    final double[][] cov=new double[P+1][P+1];
    final byte[] patch=new byte[N*4];
    int end=HISTORY, next=-1, remaining, repaired, bursts;
    void add(byte[] bytes,Consumer<byte[]> output){
        for(int off=0;off<bytes.length;){
            int n=Math.min(bytes.length-off,raw.length-end*4);
            System.arraycopy(bytes,off,raw,end*4,n);
            end+=n/4;off+=n;
            if(end*4==raw.length)process(CHUNK,output);
        }
    }
    void finish(Consumer<byte[]> output){
        if(end>HISTORY)process(end-HISTORY,output);
    }
    int sample(int i,int ch){
        int p=i*4+ch*2;
        return (raw[p]&255)|(raw[p+1]<<8);
    }
    int spike(int i){
        int v=0;
        for(int ch=0;ch<2;ch++){
            int a=sample(i-1,ch), b=sample(i,ch);
            v=Math.max(v,Math.abs(a-2*b+sample(i+1,ch)));
        }
        return v;
    }
    boolean hit(int t,int factor){
        if(t<60 || t+60>=end)return false;
        int peak=0,noise=0;
        for(int i=-2;i<=2;i++)peak=Math.max(peak,strength[t+i]);
        if(peak<22)return false;
        for(int i=20;i<60;i++)noise+=strength[t+i]+strength[t-i];
        return peak*80>factor*(noise+80);
    }
    int train(int t){
        int hits=0,last=0;
        for(int k=0;k<10;k++)if(hit(t+k*STEP,11)){hits++;last=k;}
        if(hits<4 || hits*2<last+1)return 0;
        if(last<9 && hit(t+(last+1)*STEP,5))last++;
        return last+1;
    }
    void process(int count,Consumer<byte[]> output){
        for(int i=1;i<end-1;i++)strength[i]=spike(i);
        int limit=HISTORY+count, start=HISTORY;
        for(int i=start;i<limit && i+HISTORY<=end;i++){
            if(remaining==0){
                if(strength[i]<22 || strength[i]<strength[i-1] || strength[i]<=strength[i+1] || !hit(i,5))continue;
                remaining=train(i);
                if(remaining==0)continue;
                next=i;bursts++;
            }
            if(i!=next)continue;
            int gap=i+1;
            int first=Math.max(start,gap-PAD);
            if(first>start)output.accept(Arrays.copyOfRange(raw,start*4,first*4));
            interpolate(gap,0);interpolate(gap,1);
            output.accept(Arrays.copyOfRange(patch,(first-gap+PAD)*4,patch.length));
            start=gap+PAD;repaired++;remaining--;next+=STEP;
            if(start>limit)limit=start;
        }
        if(start<limit)output.accept(Arrays.copyOfRange(raw,start*4,limit*4));
        int used=limit-HISTORY;
        end-=used;next-=used;
        System.arraycopy(raw,used*4,raw,0,end*4);
    }
    // Fit a two-sided autoregressive model to the clean audio on both sides.
    // Solve for the missing interval by minimizing prediction error in both directions.
    void interpolate(int t,int ch){
        for(double[] row:cov)Arrays.fill(row,0);
        double peak=1;
        double[] window=new double[P+1];
        for(int side:new int[]{-1,1}){
            for(int k=PAD+4;k<340-P;k++){
                for(int j=0;j<=P;j++){
                    window[j]=sample(t+side*(k+j),ch);
                    peak=Math.max(peak,Math.abs(window[j]));
                }
                for(int a=0;a<=P;a++)for(int b=0;b<=a;b++)
                    cov[a][b]+=window[a]*window[b];
            }
        }
        for(int a=0;a<=P;a++)for(int b=0;b<a;b++)cov[b][a]=cov[a][b];
        double reg=cov[0][0]*.000002+1;
        for(int i=0;i<P;i++){
            rhs[i]=cov[i+1][0]+cov[P-i-1][P];
            for(int j=0;j<=i;j++)matrix[i][j]=cov[i+1][j+1]+cov[P-i-1][P-j-1]+(i==j?reg:0);
        }
        solve(P);
        filter[0]=1;
        for(int i=1;i<=P;i++)filter[i]=-rhs[i-1];
        Arrays.fill(corr,0);
        for(int i=0;i<=P;i++)for(int j=i;j<=P;j++)corr[i]+=filter[j]*filter[j-i];
        for(int i=0;i<N;i++){
            rhs[i]=0;
            for(int j=i-P;j<=i+P;j++){
                double v=corr[Math.abs(i-j)];
                if(j<0 || j>=N)rhs[i]-=v*sample(t-PAD+j-(j>=N?LOST:0),ch);
                else if(j<=i)matrix[i][j]=v;
            }
            for(int j=0;j<i-P;j++)matrix[i][j]=0;
        }
        solve(N);
        double bound=Math.min(32767,peak*1.3);
        for(int i=0;i<N;i++){
            int v=(int)Math.round(Math.max(-bound,Math.min(bound,rhs[i])));
            patch[4*i+2*ch]=(byte)v;
            patch[4*i+2*ch+1]=(byte)(v>>8);
        }
    }
    void solve(int n){
        for(int i=0;i<n;i++){
            for(int j=0;j<=i;j++){
                double v=matrix[i][j];
                for(int k=0;k<j;k++)v-=matrix[i][k]*matrix[j][k];
                matrix[i][j]=i==j?Math.sqrt(Math.max(1e-12,v)):v/matrix[j][j];
            }
            for(int j=0;j<i;j++)rhs[i]-=matrix[i][j]*rhs[j];
            rhs[i]/=matrix[i][i];
        }
        for(int i=n-1;i>=0;i--){
            for(int j=i+1;j<n;j++)rhs[i]-=matrix[j][i]*rhs[j];
            rhs[i]/=matrix[i][i];
        }
    }
}
