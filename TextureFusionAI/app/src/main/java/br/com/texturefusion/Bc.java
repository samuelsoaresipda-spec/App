package br.com.texturefusion;
final class Bc {
  static int u(byte[] b,int p){return b[p]&255;}
  static int word(byte[] b,int p){return u(b,p)|(u(b,p+1)<<8);}
  static int rgb(int c){int r=(c>>11)&31,g=(c>>5)&63,b=c&31;return 0xff000000|((r*255/31)<<16)|((g*255/63)<<8)|b*255/31;}
  static int pack(int c){return ((((c>>16)&255)*31+127)/255<<11)|((((c>>8)&255)*63+127)/255<<5)|((c&255)*31+127)/255;}
  static int blend(int a,int b,int x,int y,int d){return 0xff000000|((((a>>16&255)*x+(b>>16&255)*y)/d)<<16)|((((a>>8&255)*x+(b>>8&255)*y)/d)<<8)|((a&255)*x+(b&255)*y)/d;}
  static void palette(int[] pal,int a,int b,boolean four){pal[0]=rgb(a);pal[1]=rgb(b);pal[2]=four?blend(pal[0],pal[1],2,1,3):blend(pal[0],pal[1],1,1,2);pal[3]=four?blend(pal[0],pal[1],1,2,3):0;}
  static int[] decode(byte[] raw,int p,int w,int h,int bs){
    int[] out=new int[w*h],pal=new int[4],ap=new int[8];
    for(int y=0;y<h;y+=4)for(int x=0;x<w;x+=4,p+=bs){
      int q=p+(bs==16?8:0),a=word(raw,q),b=word(raw,q+2);palette(pal,a,b,bs==16||a>b);
      int bits=u(raw,q+4)|(u(raw,q+5)<<8)|(u(raw,q+6)<<16)|(u(raw,q+7)<<24);long ab=0;
      if(bs==16){ap[0]=u(raw,p);ap[1]=u(raw,p+1);if(ap[0]>ap[1])for(int k=1;k<=6;k++)ap[k+1]=((7-k)*ap[0]+k*ap[1])/7;else{for(int k=1;k<=4;k++)ap[k+1]=((5-k)*ap[0]+k*ap[1])/5;ap[6]=0;ap[7]=255;}for(int k=0;k<6;k++)ab|=(long)u(raw,p+2+k)<<(8*k);}
      for(int j=0;j<16;j++){int xx=x+j%4,yy=y+j/4;if(xx>=w||yy>=h)continue;int c=pal[(bits>>>(2*j))&3];if(bs==16)c=(c&0xffffff)|(ap[(int)(ab>>>(3*j))&7]<<24);out[yy*w+xx]=c;}
    }return out;
  }
  static int dist(int a,int b){int r=(a>>16&255)-(b>>16&255),g=(a>>8&255)-(b>>8&255),z=(a&255)-(b&255);return r*r*2+g*g*3+z*z;}
  static void put(byte[] b,int p,int v){b[p]=(byte)v;b[p+1]=(byte)(v>>>8);}
  static void encodeColors(byte[] raw,int p,int w,int h,int bs,int[] pixels){
    int[] pal=new int[4],block=new int[16];
    for(int y=0;y<h;y+=4)for(int x=0;x<w;x+=4,p+=bs){
      int q=p+(bs==16?8:0),oldA=word(raw,q),oldB=word(raw,q+2),oldBits=u(raw,q+4)|(u(raw,q+5)<<8)|(u(raw,q+6)<<16)|(u(raw,q+7)<<24);
      boolean four=bs==16||oldA>oldB;int lo=0,hi=0,max=-1;
      for(int i=0;i<16;i++){int xx=Math.min(w-1,x+i%4),yy=Math.min(h-1,y+i/4);block[i]=pixels[yy*w+xx];}
      for(int i=0;i<16;i++){if(!four&&((oldBits>>>(2*i))&3)==3)continue;for(int j=i;j<16;j++){if(!four&&((oldBits>>>(2*j))&3)==3)continue;int d=dist(block[i],block[j]);if(d>max){max=d;lo=block[i];hi=block[j];}}}
      if(max<0)continue;
      int a=pack(lo),b=pack(hi);
      if(four){if(a<b){int tmp=a;a=b;b=tmp;}if(a==b&&bs==8){if(a<65535)a++;else b--;}}else if(a>b){int tmp=a;a=b;b=tmp;}
      palette(pal,a,b,four);int bits=0;
      for(int i=0;i<16;i++){int best=0,bd=Integer.MAX_VALUE;if(!four&&((oldBits>>>(2*i))&3)==3)best=3;else for(int k=0;k<(four?4:3);k++){int d=dist(block[i],pal[k]);if(d<bd){bd=d;best=k;}}bits|=best<<(i*2);}
      put(raw,q,a);put(raw,q+2,b);for(int i=0;i<4;i++)raw[q+4+i]=(byte)(bits>>>(8*i));
    }
  }
  // New dimensions require new BC blocks, including alpha; do not reuse old endpoints.
  static byte[] encodeNew(int[] pixels,int w,int h,int bs){
    byte[] raw=new byte[TextureDb.bytes(w,h,bs)];int p=0;
    for(int y=0;y<h;y+=4)for(int x=0;x<w;x+=4,p+=bs){
      if(bs==8){int bits=0;boolean transparent=false;for(int i=0;i<16;i++){int a=pixels[Math.min(h-1,y+i/4)*w+Math.min(w-1,x+i%4)]>>>24;if(a<128){bits|=3<<(2*i);transparent=true;}}
        if(!transparent){put(raw,p,1);put(raw,p+2,0);}
        for(int i=0;i<4;i++)raw[p+4+i]=(byte)(bits>>>(8*i));
      }else{
        int[] al=new int[16];int lo=255,hi=0;for(int i=0;i<16;i++){al[i]=pixels[Math.min(h-1,y+i/4)*w+Math.min(w-1,x+i%4)]>>>24;lo=Math.min(lo,al[i]);hi=Math.max(hi,al[i]);}
        raw[p]=(byte)hi;raw[p+1]=(byte)lo;int[] pal=new int[8];pal[0]=hi;pal[1]=lo;
        if(hi>lo){for(int k=1;k<=6;k++)pal[k+1]=((7-k)*hi+k*lo)/7;}
        else{for(int k=1;k<=4;k++)pal[k+1]=((5-k)*hi+k*lo)/5;pal[6]=0;pal[7]=255;}
        long bits=0;for(int i=0;i<16;i++){int best=0,err=999;for(int k=0;k<8;k++){int d=Math.abs(al[i]-pal[k]);if(d<err){err=d;best=k;}}bits|=(long)best<<(3*i);}
        for(int k=0;k<6;k++)raw[p+2+k]=(byte)(bits>>>(8*k));
      }
    }
    encodeColors(raw,0,w,h,bs,pixels);return raw;
  }
}
