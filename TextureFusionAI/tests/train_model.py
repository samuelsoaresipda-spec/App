# Small offline residual network trained only on original procedural textures.
import numpy as np
from scipy.ndimage import gaussian_filter, zoom
from numpy.lib.stride_tricks import sliding_window_view
from pathlib import Path
rng=np.random.default_rng(1247)
X=[];Y=[]
for i in range(340):
 n=48
 a=rng.normal(size=(n,n))
 b=gaussian_filter(a,rng.uniform(.3,3))
 b=(b-b.mean())/(b.std()+1e-5)
 t=np.indices((n,n))
 z=np.sin(t[0]*rng.uniform(.1,1.8)+t[1]*rng.uniform(.1,1.8)+rng.uniform(0,6))
 if i%3==0:z=np.sign(z)
 hr=np.clip(rng.uniform(.25,.75)+rng.uniform(.03,.2)*b+rng.uniform(.02,.16)*z,0,1)
 low=gaussian_filter(hr,rng.uniform(.45,1.1))
 if i%2: low=zoom(zoom(low,.5,order=1),2,order=1)
 low=np.clip(low+rng.normal(0,.008,low.shape),0,1)
 patch=sliding_window_view(np.pad(low,1,mode='wrap'),(3,3)).reshape(-1,9)
 pix=low.ravel()
 idx=rng.choice(len(pix),480,replace=False)
 X.append((patch[idx]-pix[idx,None]).astype('float32'));Y.append((hr.ravel()[idx]-pix[idx]).astype('float32'))
X=np.concatenate(X);Y=np.concatenate(Y)[:,None]
N=16
W=rng.normal(0,.25,(9,N)).astype('float32');b=np.zeros(N,'float32');V=rng.normal(0,.12,(N,1)).astype('float32');c=np.zeros(1,'float32')
params=[W,b,V,c]; m=[np.zeros_like(p) for p in params];v=[np.zeros_like(p) for p in params]; step=0
for ep in range(22):
 for ids in np.array_split(rng.permutation(len(X)),180):
  xx=X[ids];yy=Y[ids];z=xx@W+b;h=np.maximum(z,0);pred=h@V+c;d=2*(pred-yy)/len(ids);dz=(d@V.T)*(z>0)
  grads=[xx.T@dz,dz.sum(0),h.T@d,d.sum(0)];step+=1
  for j,(p,g) in enumerate(zip(params,grads)):
   m[j]=.9*m[j]+.1*g;v[j]=.999*v[j]+.001*g*g;p-=.002*(m[j]/(1-.9**step))/(np.sqrt(v[j]/(1-.999**step))+1e-7)
print('baseline MSE',float((Y**2).mean()),'trained MSE',float(((np.maximum(X@W+b,0)@V+c-Y)**2).mean()))
def arr(a):return '{'+','.join(f'{x:.8f}f' for x in a.ravel())+'}'
src='package br.com.texturefusion;\nfinal class NeuralWeights {\n'+''.join('static final float[] '+name+'='+arr(a)+';\n' for name,a in [('W',W),('B',b),('V',V),('C',c)])+'}\n'
Path(__file__).resolve().parents[1].joinpath('app/src/main/java/br/com/texturefusion/NeuralWeights.java').write_text(src)
