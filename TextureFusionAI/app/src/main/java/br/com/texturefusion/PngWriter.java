package br.com.texturefusion;

import java.io.*;
import java.util.*;
import java.util.zip.*;
import java.nio.charset.StandardCharsets;

/** PNG32 writer: lossless RGBA, including RGB values under transparent pixels. */
final class PngWriter {
  private static final byte[] SIG={(byte)137,80,78,71,13,10,26,10};
  private static void chunk(DataOutputStream out,String name,byte[] data,int n)throws IOException{
    byte[] type=name.getBytes(StandardCharsets.US_ASCII);CRC32 crc=new CRC32();crc.update(type);crc.update(data,0,n);
    out.writeInt(n);out.write(type);out.write(data,0,n);out.writeInt((int)crc.getValue());
  }
  private static final class Idat extends OutputStream{
    final DataOutputStream out;final byte[] buf=new byte[65536];int used;
    Idat(DataOutputStream out){this.out=out;}
    @Override public void write(int b)throws IOException{buf[used++]=(byte)b;if(used==buf.length)flush();}
    @Override public void write(byte[] b,int off,int len)throws IOException{
      while(len>0){int n=Math.min(len,buf.length-used);System.arraycopy(b,off,buf,used,n);used+=n;off+=n;len-=n;if(used==buf.length)flush();}
    }
    @Override public void flush()throws IOException{if(used>0){chunk(out,"IDAT",buf,used);used=0;}}
    @Override public void close()throws IOException{flush();}
  }
  static void write(OutputStream os,int[] pixels,int w,int h)throws IOException{
    if(os==null||w<1||h<1||w>4096||h>4096||pixels.length!=(long)w*h)throw new IOException("PNG: dimensões inválidas");
    DataOutputStream out=new DataOutputStream(new BufferedOutputStream(os,65536));out.write(SIG);
    ByteArrayOutputStream hb=new ByteArrayOutputStream(13);DataOutputStream header=new DataOutputStream(hb);header.writeInt(w);header.writeInt(h);
    header.writeByte(8);header.writeByte(6);header.writeByte(0);header.writeByte(0);header.writeByte(0);chunk(out,"IHDR",hb.toByteArray(),13);
    Deflater z=new Deflater(Deflater.BEST_SPEED);Idat idat=new Idat(out);
    try(DeflaterOutputStream def=new DeflaterOutputStream(idat,z,16384)){
      byte[] prev=new byte[w*4],row=new byte[w*4],filtered=new byte[w*4+1];
      for(int y=0;y<h;y++){
        for(int x=0;x<w;x++){int p=pixels[y*w+x],i=x*4;row[i]=(byte)(p>>>16);row[i+1]=(byte)(p>>>8);row[i+2]=(byte)p;row[i+3]=(byte)(p>>>24);}
        long sub=0,up=0,none=0;
        for(int i=0;i<row.length;i++){int v=row[i]&255;none+=Math.abs((byte)v);sub+=Math.abs((byte)(v-(i>=4?row[i-4]&255:0)));up+=Math.abs((byte)(v-(prev[i]&255)));}
        int filter=up<sub&&up<none?2:sub<none?1:0;filtered[0]=(byte)filter;
        for(int i=0;i<row.length;i++){int v=row[i]&255;if(filter==1&&i>=4)v-=row[i-4]&255;else if(filter==2)v-=prev[i]&255;filtered[i+1]=(byte)v;}
        def.write(filtered);byte[] t=prev;prev=row;row=t;
      }
      def.finish();
    }finally{z.end();}
    chunk(out,"IEND",new byte[0],0);out.flush();
  }
  static String filename(String raw,int index,Set<String> used){
    String base=raw==null?"":raw.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]","_").trim().replaceAll("[. ]+$","");
    if(base.toLowerCase(Locale.ROOT).endsWith(".png"))base=base.substring(0,base.length()-4);
    if(base.isEmpty()||base.equals(".")||base.equals(".."))base=String.format(Locale.ROOT,"Textura_%05d",index);
    if(base.length()>120)base=base.substring(0,120);
    String f=base+".png";int n=0;
    while(!used.add(f.toLowerCase(Locale.ROOT)))f=base+String.format(Locale.ROOT,"__%05d%s.png",index,n++==0?"":"_"+n);
    return f;
  }
  static String csv(String text){return "\""+(text==null?"":text.replace("\"","\"\""))+"\"";}
}
