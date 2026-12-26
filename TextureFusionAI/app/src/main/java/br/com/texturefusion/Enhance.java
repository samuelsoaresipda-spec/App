package br.com.texturefusion;
final class Enhance {
  static class Settings {
    final float light,contrast,sat,sharp,ai;
    Settings(float l,float c,float s,float sh,float a){light=l;contrast=c;sat=s;sharp=sh;ai=a;}
  }
  static float lum(int c){return .2126f*(c>>16&255)+.7152f*(c>>8&255)+.0722f*(c&255);}
  static int clip(float x){return Math.max(0,Math.min(255,Math.round(x)));}
  static int[] process(int[] src,int w,int h,Settings s){
    int[] out=new int[src.length];float[] ys=new float[src.length];for(int i=0;i<src.length;i++)ys[i]=lum(src[i]);
    float[] patch=new float[9];float[] W=NeuralWeights.W,B=NeuralWeights.B,V=NeuralWeights.V;
    for(int y=0;y<h;y++)for(int x=0;x<w;x++){
      int i=y*w+x,c=src[i];float gray=ys[i],avg=0;
      for(int j=0;j<9;j++){int xx=(x+j%3-1+w)%w,yy=(y+j/3-1+h)%h;float val=ys[yy*w+xx];patch[j]=(val-gray)/255f;avg+=val;}
      float detail=s.sharp*(gray-avg/9f),nn=0;
      if(s.ai!=0){nn=NeuralWeights.C[0];for(int k=0;k<16;k++){float z=B[k];for(int j=0;j<9;j++)z+=patch[j]*W[j*16+k];nn+=Math.max(0,z)*V[k];}detail+=Math.max(-36,Math.min(36,nn*255))*s.ai;}
      float r=gray+((c>>16&255)-gray)*s.sat,g=gray+((c>>8&255)-gray)*s.sat,b=gray+((c&255)-gray)*s.sat;
      out[i]=(c&0xff000000)|(clip((r-128)*s.contrast+128+s.light+detail)<<16)|(clip((g-128)*s.contrast+128+s.light+detail)<<8)|clip((b-128)*s.contrast+128+s.light+detail);
    }return out;
  }
  static int[] resize(int[] src,int w,int h,int tw,int th){
    int[] out=new int[tw*th];for(int y=0;y<th;y++){float yy=(y+.5f)*h/th-.5f;int y0=(int)Math.floor(yy);float fy=yy-y0;int ya=(y0+h)%h,yb=(y0+1+h)%h;
      for(int x=0;x<tw;x++){float xx=(x+.5f)*w/tw-.5f;int x0=(int)Math.floor(xx);float fx=xx-x0;int xa=(x0+w)%w,xb=(x0+1+w)%w;int a=src[ya*w+xa],b=src[ya*w+xb],c=src[yb*w+xa],d=src[yb*w+xb],z=0;
        for(int k=0;k<32;k+=8)z|=clip(((a>>>k&255)*(1-fx)+(b>>>k&255)*fx)*(1-fy)+((c>>>k&255)*(1-fx)+(d>>>k&255)*fx)*fy)<<k;out[y*tw+x]=z;}
    }return out;
  }
}
