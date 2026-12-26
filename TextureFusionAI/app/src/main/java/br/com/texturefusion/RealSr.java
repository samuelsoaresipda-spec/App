package br.com.texturefusion;
import ai.onnxruntime.*;
import android.content.Context;
import java.io.*;
import java.nio.FloatBuffer;
import java.util.Collections;
import java.util.function.BooleanSupplier;

final class RealSr {
  interface Progress {void update(int done,int total);}
  private OrtSession session;
  private OrtEnvironment env;
  private void init(Context c)throws Exception{
    if(session!=null)return;env=OrtEnvironment.getEnvironment();
    byte[] model;try(InputStream i=c.getAssets().open("realesr-general-x4v3.onnx");ByteArrayOutputStream b=new ByteArrayOutputStream()){byte[] buf=new byte[65536];int n;while((n=i.read(buf))>0)b.write(buf,0,n);model=b.toByteArray();}
    try(OrtSession.SessionOptions opts=new OrtSession.SessionOptions()){
      opts.setIntraOpNumThreads(Math.min(4,Runtime.getRuntime().availableProcessors()));opts.setInterOpNumThreads(1);opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
      session=env.createSession(model,opts);
    }
  }
  // Real-ESRGAN general x4v3; overlap and wrapped edges for repeatable texture tiles.
  int[] run(Context c,int[] src,int w,int h,int scale,BooleanSupplier cancel,Progress progress)throws Exception{
    if(scale!=2&&scale!=4)throw new IllegalArgumentException("Escolha 2× ou 4×");
    int tw=w*scale,th=h*scale;if(tw>4096||th>4096)throw new IOException("Limite de 4096 pixels por lado");
    if((long)tw*th*20>Runtime.getRuntime().maxMemory())throw new IOException("Resolução grande demais para a memória disponível");
    init(c);int[] dst=new int[tw*th];int tile=80,pad=20,total=((w+tile-1)/tile)*((h+tile-1)/tile),done=0,ratio=4/scale;
    for(int y=0;y<h;y+=tile)for(int x=0;x<w;x+=tile){
      if(cancel.getAsBoolean())throw new IOException("IA cancelada");int cw=Math.min(tile,w-x),ch=Math.min(tile,h-y),iw=cw+pad*2,ih=ch+pad*2,n=iw*ih;float[] input=new float[n*3];
      for(int yy=0;yy<ih;yy++)for(int xx=0;xx<iw;xx++){int p=src[Math.floorMod(y+yy-pad,h)*w+Math.floorMod(x+xx-pad,w)],i=yy*iw+xx;input[i]=(p>>16&255)/255f;input[n+i]=(p>>8&255)/255f;input[2*n+i]=(p&255)/255f;}
      try(OnnxTensor tensor=OnnxTensor.createTensor(env,FloatBuffer.wrap(input),new long[]{1,3,ih,iw});OrtSession.Result result=session.run(Collections.singletonMap("input",tensor))){
        float[][][][] out=(float[][][][])result.get(0).getValue();
        if(out.length!=1||out[0].length!=3||out[0][0].length!=ih*4||out[0][0][0].length!=iw*4)throw new IOException("Saída inesperada do modelo");
        for(int yy=0;yy<ch*scale;yy++)for(int xx=0;xx<cw*scale;xx++){
          int oy=pad*4+yy*ratio,ox=pad*4+xx*ratio;int color=0xff000000;
          for(int k=0;k<3;k++){float v=0;for(int a=0;a<ratio;a++)for(int b=0;b<ratio;b++)v+=out[0][k][oy+a][ox+b];color|=Enhance.clip(v*255/(ratio*ratio))<<(16-k*8);}
          dst[(y*scale+yy)*tw+x*scale+xx]=color;
        }
      }
      progress.update(++done,total);
    }
    int[] alpha=Enhance.resize(src,w,h,tw,th);for(int i=0;i<dst.length;i++)dst[i]=(dst[i]&0xffffff)|(alpha[i]&0xff000000);
    return dst;
  }
  void close(){if(session!=null)try{session.close();}catch(Exception ignored){}session=null;}
}
