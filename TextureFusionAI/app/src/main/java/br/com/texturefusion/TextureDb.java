package br.com.texturefusion;
import java.io.*;
import java.util.*;
import java.util.regex.*;

public final class TextureDb implements Closeable {
  public static final class Entry {
    public int index, offset, end, id, width, height, flags, marker, block;
    public String name;
    public boolean valid=true;
    public boolean editable(){return valid && block!=0 && width>0 && height>0 && width<=4096 && height<=4096;}
    public String toString(){return name+"  ·  "+width+" × "+height+"  ·  "+(block==8?"BC1":block==16?"BC3":"Original");}
  }
  public interface Progress { void update(int done,int total) throws IOException; }
  public interface Edit { int[] apply(Entry e,int[] pixels,int w,int h) throws IOException; default int scale(){return 1;} default boolean replaceAlpha(){return false;} default void release(){} }
  private final RandomAccessFile data;
  private final int[] offsets;
  public final ArrayList<Entry> entries=new ArrayList<>();
  private final TreeMap<Integer,Entry> byOffset=new TreeMap<>();
  static int read32(RandomAccessFile f)throws IOException{return Integer.reverseBytes(f.readInt());}
  static int read16(RandomAccessFile f)throws IOException{return Short.toUnsignedInt(Short.reverseBytes(f.readShort()));}
  static void write32(DataOutputStream f,int v)throws IOException{f.writeInt(Integer.reverseBytes(v));}
  static void write16(DataOutputStream f,int v)throws IOException{f.writeShort(Short.reverseBytes((short)v));}
  public TextureDb(File dat,File toc,File txt)throws IOException {
    data=new RandomAccessFile(dat,"r");
    try(RandomAccessFile t=new RandomAccessFile(toc,"r")){
      if(t.length()<8 || t.length()%4!=0 || t.length()>4000000 || data.length()>Integer.MAX_VALUE)throw new IOException("TOC inválido");
      if(Integer.toUnsignedLong(read32(t))!=data.length())throw new IOException("DAT e TOC não pertencem ao mesmo arquivo");
      offsets=new int[(int)t.length()/4-1];
      for(int i=0;i<offsets.length;i++){int p=offsets[i]=read32(t);if(p==-1)continue;if(p<0||p+16L>data.length())throw new IOException("Índice inválido "+i);
        if(!byOffset.containsKey(p)){Entry e=new Entry();e.index=i;e.offset=p;e.name=String.format(Locale.ROOT,"Textura %05d",i);byOffset.put(p,e);}
      }
      if(byOffset.isEmpty()||byOffset.firstKey()!=0)throw new IOException("Banco sem registros válidos");
      for(Entry e:byOffset.values()){Integer next=byOffset.higherKey(e.offset);e.end=next==null?(int)data.length():next;data.seek(e.offset);
        e.id=read32(data);e.width=read16(data);int h=read16(data);e.height=h&32767;e.flags=h&32768;
        int n=read32(data);e.marker=read32(data);
        if(n<4||e.offset+12L+n!=e.end)throw new IOException("Registro inválido: "+e.index);
        int c=e.id>>>16;e.block=c==0x83f0?8:c==0x83f3?16:0;
        entries.add(e);
      }
      if(txt!=null)loadNames(txt);
    }catch(IOException|RuntimeException e){data.close();throw e;}
  }
  public void loadNames(File f)throws IOException{
    ArrayList<String> names=new ArrayList<>();Pattern pat=Pattern.compile("^\\s*\"([^\"]+)\"");
    try(BufferedReader br=new BufferedReader(new InputStreamReader(new FileInputStream(f),"ISO-8859-1"))){String s;while((s=br.readLine())!=null){Matcher m=pat.matcher(s);if(m.find())names.add(m.group(1));}}
    if(names.size()!=offsets.length)throw new IOException("TXT de outro banco: "+names.size()+" nomes, "+offsets.length+" índices");
    for(Entry e:entries)e.name=names.get(e.index);
  }
  static int bytes(int w,int h,int b){return ((w+3)/4)*((h+3)/4)*b;}
  byte[] expand(Entry e)throws IOException{
    if(!e.editable())throw new IOException("Formato não editável");
    int cap=0,w=e.width,h=e.height;
    while(true){cap+=bytes(w,h,e.block);if(w==1&&h==1)break;w=Math.max(1,w/2);h=Math.max(1,h/2);}
    data.seek(e.offset+16L);byte[] in=new byte[e.end-e.offset-16];data.readFully(in);
    if(e.marker==0){if(in.length>cap||in.length% e.block!=0)throw new IOException("Dados BC inválidos");return in;}
    if(e.marker<0||e.marker>255)throw new IOException("RLE desconhecido");
    byte[] out=new byte[cap];int i=0,j=0;
    while(i<in.length){int count=1;if((in[i]&255)==e.marker){if(i+2>in.length)throw new IOException("RLE truncado");count=in[i+1]&255;i+=2;}
      if(count==0||i+e.block>in.length||j+(long)count*e.block>out.length)throw new IOException("RLE inválido");
      for(int k=0;k<count;k++){System.arraycopy(in,i,out,j,e.block);j+=e.block;}i+=e.block;
    }
    return Arrays.copyOf(out,j);
  }
  public synchronized int validateAll(Progress cb)throws IOException {
    int done=0,valid=0;
    for(Entry e:entries){if(cb!=null && done%128==0)cb.update(done,entries.size());done++;
      if(!e.editable())continue;
      try{byte[] raw=expand(e);int p=0,w=e.width,h=e.height;
        if(raw.length<bytes(w,h,e.block))throw new IOException("Mip truncado");
        while(p<raw.length){p+=bytes(w,h,e.block);if(w==1&&h==1&&p<raw.length)throw new IOException("Mip extra");w=Math.max(1,w/2);h=Math.max(1,h/2);}
        if(p!=raw.length)throw new IOException("Mip incompleto");valid++;
      }catch(IOException ex){e.valid=false;}
    }return valid;
  }
  public synchronized int[] preview(Entry e)throws IOException{byte[] raw=expand(e);if(raw.length<bytes(e.width,e.height,e.block))throw new IOException("Textura truncada");return Bc.decode(raw,0,e.width,e.height,e.block);}
  public static final class Thumb {
    public final int[] pixels; public final int w,h;
    Thumb(int[] p,int w,int h){pixels=p;this.w=w;this.h=h;}
  }
  public synchronized Thumb thumbnail(Entry e)throws IOException{
    byte[] raw=expand(e);int p=0,w=e.width,h=e.height;
    while(Math.max(w,h)>128){int nw=Math.max(1,w/2),nh=Math.max(1,h/2),n=bytes(w,h,e.block);if(p+n+bytes(nw,nh,e.block)>raw.length)break;p+=n;w=nw;h=nh;}
    if(Math.max(w,h)<=256)return new Thumb(Bc.decode(raw,p,w,h,e.block),w,h);
    float scale=128f/Math.max(w,h);int tw=Math.max(1,Math.round(w*scale)),th=Math.max(1,Math.round(h*scale));int[] dst=new int[tw*th];int last=-1;int[] block=null;
    for(int y=0;y<th;y++)for(int x=0;x<tw;x++){int sx=x*w/tw,sy=y*h/th;int at=p+((sy/4)*((w+3)/4)+sx/4)*e.block;if(at!=last){block=Bc.decode(raw,at,4,4,e.block);last=at;}dst[y*tw+x]=block[(sy%4)*4+sx%4];}
    return new Thumb(dst,tw,th);
  }
  /** Preview of the actual top mip after BC compression, using the same rules as export. */
  public synchronized Thumb previewEdited(Entry e,Edit edit)throws IOException{
    try{
      byte[] raw=expand(e);int w=e.width,h=e.height,ow=scaled(w,edit.scale()),oh=scaled(h,edit.scale());
      int[] original=Bc.decode(raw,0,w,h,e.block),base=edit.scale()>1?Enhance.resize(original,w,h,ow,oh):original;
      int[] result=edit.apply(e,base,ow,oh);if(result==null||result.length!=base.length)throw new IOException("Resolução incompatível");
      if(edit.scale()>1&&!edit.replaceAlpha())for(int k=0;k<result.length;k++)result[k]=(result[k]&0xffffff)|(base[k]&0xff000000);
      if(edit.scale()>1||edit.replaceAlpha())raw=Bc.encodeNew(result,ow,oh,e.block);else Bc.encodeColors(raw,0,w,h,e.block,result);
      int[] decoded=Bc.decode(raw,0,ow,oh,e.block);float f=Math.min(1f,768f/Math.max(ow,oh));int tw=Math.max(1,Math.round(ow*f)),th=Math.max(1,Math.round(oh*f));
      return new Thumb(tw==ow&&th==oh?decoded:Enhance.resize(decoded,ow,oh,tw,th),tw,th);
    }finally{edit.release();}
  }
  public static int scaled(int dimension,int scale){return Math.min(4096,dimension*scale);}
  public void exportTxt(File input,File output,Map<Integer,Edit> edits)throws IOException{
    // Preserve bytes, including original CRLF/LF line endings and encoding.
    String all;try(InputStream in=new FileInputStream(input);ByteArrayOutputStream b=new ByteArrayOutputStream()){byte[] buf=new byte[65536];int n;while((n=in.read(buf))>=0)b.write(buf,0,n);all=new String(b.toByteArray(),"ISO-8859-1");}
    Pattern pattern=Pattern.compile("(?m)^([^\r\n]*)(\r?\n|$)");Matcher m=pattern.matcher(all);StringBuilder out=new StringBuilder(all.length()+128);int index=0;int changed=0;
    while(m.find()){String line=m.group(1);if(line.trim().startsWith("\"")){int i=index++;if(i>=offsets.length)throw new IOException("TXT incompatível");Entry e=byOffset.get(offsets[i]);Edit edit=e==null?null:edits.get(e.index);if(edit!=null&&edit.scale()>1&&line.contains("width=")&&line.contains("height=")){line=line.replaceFirst("\\bwidth=\\d+","width="+scaled(e.width,edit.scale())).replaceFirst("\\bheight=\\d+","height="+scaled(e.height,edit.scale()));changed++;}}out.append(line).append(m.group(2));}
    if(index!=offsets.length)throw new IOException("TXT incompatível");try(OutputStream os=new FileOutputStream(output)){os.write(out.toString().getBytes("ISO-8859-1"));}
  }
  public synchronized int export(File dat,File toc,Map<Integer,Edit> edits,Progress cb)throws IOException{
    return export(dat,toc,edits,cb,null);
  }
  /** With failures supplied, invalid replacements are skipped; all original records remain intact. */
  public synchronized int export(File dat,File toc,Map<Integer,Edit> edits,Progress cb,Map<Integer,String> failures)throws IOException{
    if(edits.isEmpty())throw new IOException("Nenhuma textura selecionada");
    int[] result=offsets.clone();HashMap<Integer,Integer> positions=new HashMap<>();long pos=0;int done=0,changed=0;
    try(DataOutputStream out=new DataOutputStream(new BufferedOutputStream(new FileOutputStream(dat),65536))){
      byte[] buf=new byte[65536];
      for(Entry e:entries){
        if(cb!=null)cb.update(done++,entries.size());
        if(pos>Integer.MAX_VALUE)throw new IOException("Banco grande demais");
        positions.put(e.offset,(int)pos);
        Edit edit=edits.get(e.index);
        if(edit==null){data.seek(e.offset);int left=e.end-e.offset;while(left>0){int n=Math.min(left,buf.length);data.readFully(buf,0,n);out.write(buf,0,n);left-=n;}pos+=e.end-e.offset;continue;}
        byte[] raw;int ow=e.width,oh=e.height;
        try{
        raw=expand(e);int p=0,w=e.width,h=e.height;
        if(edit.scale()>1){
          ow=scaled(w,edit.scale());oh=scaled(h,edit.scale());if(ow==w&&oh==h)throw new IOException("A textura já está no limite de resolução");
          int count=0,tw=w,th=h;int lastW=w,lastH=h;
          while(p<raw.length){int n=bytes(tw,th,e.block);if(p+n>raw.length)throw new IOException("Mip incompleto");p+=n;count++;lastW=tw;lastH=th;tw=Math.max(1,tw/2);th=Math.max(1,th/2);}
          int[] orig=Bc.decode(raw,0,w,h,e.block);int[] up=Enhance.resize(orig,w,h,ow,oh);int[] edited=edit.apply(e,up,ow,oh);if(edited==null||edited.length!=up.length)throw new IOException("Resolução incompatível");
          if(!edit.replaceAlpha())for(int k=0;k<edited.length;k++)edited[k]=(edited[k]&0xffffff)|(up[k]&0xff000000);
          ByteArrayOutputStream blocks=new ByteArrayOutputStream();tw=ow;th=oh;int[] mip=edited;
          while(true){byte[] b=Bc.encodeNew(mip,tw,th,e.block);blocks.write(b);if(cb!=null)cb.update(done,entries.size());
            if(count==1||(tw<=lastW&&th<=lastH)||(tw==1&&th==1))break;
            int nw=Math.max(1,tw/2),nh=Math.max(1,th/2);mip=Enhance.resize(mip,tw,th,nw,nh);tw=nw;th=nh;}
          raw=blocks.toByteArray();
        }else{
        while(p<raw.length){int n=bytes(w,h,e.block);if(p+n>raw.length)throw new IOException("Mip incompleto: "+e.name);
          int[] pixels=Bc.decode(raw,p,w,h,e.block);int[] edited=edit.apply(e,pixels,w,h);
          if(edited==null||edited.length!=pixels.length)throw new IOException("Tamanho de textura incompatível");
          if(edit.replaceAlpha()){byte[] b=Bc.encodeNew(edited,w,h,e.block);System.arraycopy(b,0,raw,p,n);}else Bc.encodeColors(raw,p,w,h,e.block,edited);p+=n;
          if(w==1&&h==1&&p<raw.length)throw new IOException("Mip extra");
          w=Math.max(1,w/2);h=Math.max(1,h/2);
        }
        if(p<bytes(e.width,e.height,e.block))throw new IOException("Textura truncada");
        }
        }catch(IOException|RuntimeException ex){
          if(failures==null)throw ex;
          if(cb!=null)cb.update(done,entries.size()); // propagate cancellation
          failures.put(e.index,ex.getMessage()==null?ex.getClass().getSimpleName():ex.getMessage());
          data.seek(e.offset);int left=e.end-e.offset;while(left>0){int n=Math.min(left,buf.length);data.readFully(buf,0,n);out.write(buf,0,n);left-=n;}pos+=e.end-e.offset;continue;
        }finally{edit.release();}
                write32(out,e.id);write16(out,ow);write16(out,oh|e.flags);write32(out,raw.length+4);write32(out,0);out.write(raw);pos+=16L+raw.length;changed++;
      }
    }catch(IOException|RuntimeException e){dat.delete();throw e;}
    if(pos>Integer.MAX_VALUE){dat.delete();throw new IOException("Banco grande demais");}
    for(int i=0;i<result.length;i++)if(result[i]!=-1)result[i]=positions.get(result[i]);
    try(DataOutputStream out=new DataOutputStream(new BufferedOutputStream(new FileOutputStream(toc)))){write32(out,(int)pos);for(int p:result)write32(out,p);}
    catch(IOException e){dat.delete();toc.delete();throw e;}
    try(TextureDb verify=new TextureDb(dat,toc,null)){if(verify.entries.size()!=entries.size())throw new IOException("Verificação de exportação falhou");}
    if(cb!=null)cb.update(entries.size(),entries.size());
    return changed;
  }
  @Override public synchronized void close()throws IOException{data.close();}
}
