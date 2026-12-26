package br.com.texturefusion;

import java.io.*;
import java.util.*;

/** Lists actual files on disk, independently of Android's media index. */
final class LocalPngFolder {
  static final class Scan {
    final ArrayList<File> pngs=new ArrayList<>();
    File index;
  }
  static boolean isPng(String name){return name.toLowerCase(Locale.ROOT).endsWith(".png");}
  static Scan scan(File folder)throws IOException{
    File[] files=folder.listFiles();
    if(files==null)throw new IOException("Não foi possível ler a pasta. Confira a permissão de armazenamento.");
    Scan result=new Scan();
    for(File f:files){
      if(!f.isFile())continue;
      if(f.getName().equalsIgnoreCase("_indice.csv"))result.index=f;
      else if(isPng(f.getName()))result.pngs.add(f);
      if(result.pngs.size()>50000)throw new IOException("Mais de 50 mil PNGs. Divida a pasta.");
    }
    Collections.sort(result.pngs,(a,b)->a.getName().compareToIgnoreCase(b.getName()));
    return result;
  }
}
