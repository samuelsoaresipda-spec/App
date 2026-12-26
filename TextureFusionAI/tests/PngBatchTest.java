package br.com.texturefusion;
import java.io.*;import java.util.*;import java.awt.image.BufferedImage;import javax.imageio.ImageIO;
public class PngBatchTest {
 static final OutputStream SINK=new OutputStream(){public void write(int b){}public void write(byte[] b,int off,int len){}};
 public static void main(String[] args)throws Exception{
  File dat=new File(args[0]),toc=new File(args[1]),txt=new File(args[2]);long start=System.nanoTime();int valid=0,skip=0,verified=0;Set<String> names=new HashSet<>();
  try(TextureDb db=new TextureDb(dat,toc,txt)){db.validateAll(null);for(TextureDb.Entry e:db.entries){if(!e.editable()){skip++;continue;}int[] px=db.preview(e);String name=PngWriter.filename(e.name,e.index,names);
    if(!name.endsWith(".png"))throw new AssertionError("extension");
    if(valid%400==0||e.name.toLowerCase(Locale.ROOT).contains("ambulan")){
      ByteArrayOutputStream b=new ByteArrayOutputStream();PngWriter.write(b,px,e.width,e.height);BufferedImage im=ImageIO.read(new ByteArrayInputStream(b.toByteArray()));
      if(im==null||im.getWidth()!=e.width||im.getHeight()!=e.height)throw new AssertionError("PNG image dimensions");
      int[] dec=im.getRGB(0,0,e.width,e.height,null,0,e.width);if(!Arrays.equals(px,dec))throw new AssertionError("RGBA mismatch "+e.name);
      verified++;
    }else PngWriter.write(SINK,px,e.width,e.height);
    valid++;if(valid%1000==0)System.out.println("encoded "+valid);
  }}
  if(names.size()!=valid)throw new AssertionError("duplicate file name");
  // Verify transparent RGB and duplicate sanitized names.
  ByteArrayOutputStream b=new ByteArrayOutputStream();int[] p={0x00010203,0x80ABCDEF,0xFFFFFFFF,0x01020304};PngWriter.write(b,p,2,2);
  BufferedImage im=ImageIO.read(new ByteArrayInputStream(b.toByteArray()));if(!Arrays.equals(p,im.getRGB(0,0,2,2,null,0,2)))throw new AssertionError("alpha exact");
  Set<String> names2=new HashSet<>();String a=PngWriter.filename("A/Name",5,names2),c=PngWriter.filename("a_name",8,names2);if(a.equalsIgnoreCase(c))throw new AssertionError("collision");
  System.out.println("PASS encoded="+valid+" skipped="+skip+" pixel_exact_sample="+verified+" unique="+names.size()+" elapsed="+((System.nanoTime()-start)/1000000000)+"s");
 }
}
