# Sinh mã iosui từ app (bản gốc duy nhất). Chạy từ thư mục gốc dự án. Đừng sửa iosui/src bằng tay.
import re,os,shutil,glob
J='app/src/main/java/com/wds/storage'; M='iosui/src/main'; O=M+'/java/com/wds/iosui'
skip={'Common','Format','OwnerConsent','PinDialogs','Unrestricted','Brand','OpenDocumentRW'}
files=[f for f in glob.glob(J+'/ui/theme/*.kt')+glob.glob(J+'/ui/common/*.kt') if os.path.basename(f)[:-3] not in skip]+[J+'/Loc.kt']
shutil.rmtree(M,True)
for f in files+glob.glob('app/src/main/java/io/**/*.kt',recursive=True):
    d=f.replace(J,O) if f.startswith(J) else f.replace('app/src/main',M)
    os.makedirs(os.path.dirname(d),exist_ok=True)
    s=open(f,encoding='utf-8').read().replace('com.wds.storage','com.wds.iosui')
    open(d,'w',encoding='utf-8').write(s)
src=''.join(open(f,encoding='utf-8').read() for f in glob.glob(M+'/java/**/*.kt',recursive=True))
keys=set(re.findall(r'R\.string\.(\w+)',src))
for v in ['values','values-vi']:
    x=open(f'app/src/main/res/{v}/strings.xml',encoding='utf-8').read()
    got=[m.group(0) for m in re.finditer(r'<string name="(\w+)"[^>]*>.*?</string>',x,re.S) if m.group(1) in keys]
    os.makedirs(f'{M}/res/{v}',exist_ok=True)
    open(f'{M}/res/{v}/strings.xml','w',encoding='utf-8').write('<resources>\n    '+'\n    '.join(got)+'\n</resources>\n')
for kind,name in set(re.findall(r'R\.(font|drawable|raw|xml|mipmap|color|dimen|id)\.(\w+)',src)):
    g=glob.glob(f'app/src/main/res/{kind}*/{name}.*')
    for p in g:
        d=p.replace('app/src/main',M); os.makedirs(os.path.dirname(d),exist_ok=True); shutil.copy(p,d)
