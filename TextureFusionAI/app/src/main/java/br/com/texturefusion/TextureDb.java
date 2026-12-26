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
  public interface Edit { int[] apply(Entry e,int[] pixels,int w,int h) throws IOException; }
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
  public synchronized int export(File dat,File toc,Map<Integer,Edit> edits,Progress cb)throws IOException{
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
        byte[] raw=expand(e);int p=0,w=e.width,h=e.height;
        while(p<raw.length){int n=bytes(w,h,e.block);if(p+n>raw.length)throw new IOException("Mip incompleto: "+e.name);
          int[] pixels=Bc.decode(raw,p,w,h,e.block);int[] edited=edit.apply(e,pixels,w,h);
          if(edited==null||edited.length!=pixels.length)throw new IOException("Tamanho de textura incompatível");
          Bc.encodeColors(raw,p,w,h,e.block,edited);p+=n;
          if(w==1&&h==1&&p<raw.length)throw new IOException("Mip extra");
          w=Math.max(1,w/2);h=Math.max(1,h/2);
        }
        if(p<bytes(e.width,e.height,e.block))throw new IOException("Textura truncada");
        write32(out,e.id);write16(out,e.width);write16(out,e.height|e.flags);write32(out,raw.length+4);write32(out,0);out.write(raw);pos+=16L+raw.length;changed++;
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
  @Override public void close()throws IOException{data.close();}
}
