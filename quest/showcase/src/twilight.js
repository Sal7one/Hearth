import * as T from 'three'

const mix=T.MathUtils.lerp
// Soft additive light discs keep the small bulbs luminous without a full-frame bloom pass.
export function makeTwilight(scene,{sun,fill,rim,sky}) {
  const night = new T.Group()
  scene.add(night)
  const lamp=new T.PointLight(0xffa554,0,4.5,1.75)
  lamp.position.set(.38,1.10,-1.2)
  const bounce=new T.PointLight(0xffbc8c,0,4.3,1.7)
  bounce.position.set(-.45,.92,1.54)
  const moon=new T.PointLight(0x5de7ff,0,3.7)
  moon.position.set(-1.76,1.12,-1.25)
  const key=new T.PointLight(0xffce9a,0,3.6,1.7)
  key.position.set(1.25,1.28,1.3)
  scene.add(lamp,bounce,moon,key)
  const cvs=document.createElement('canvas'); cvs.width=cvs.height=128
  const c=cvs.getContext('2d'),r=c.createRadialGradient(64,64,0,64,64,64)
  for(const [p,a] of [[0,1],[.08,.8],[.28,.35],[.57,.10],[1,0]])r.addColorStop(p,'rgba(255,255,255,'+a+')')
  c.fillStyle=r;c.fillRect(0,0,128,128)
  const map=new T.CanvasTexture(cvs)
  const glow=(x,y,z,color,size)=>{
    const m=new T.SpriteMaterial({map,color,transparent:true,blending:T.AdditiveBlending,depthWrite:false})
    const s=new T.Sprite(m)
    s.position.set(x,y,z);s.scale.setScalar(size);night.add(s)
    return m
  }
  const lights=[]
  const bulbMat=new T.MeshBasicMaterial({color:0xffeca1,transparent:true})
  const cordMat=new T.MeshBasicMaterial({color:0x4b3038,transparent:true})
  const cordPoints=[]
  for(let j=0;j<=48;j++){
    const x=(j-24)*.215,y=1.54-.36*Math.abs(Math.sin((x-.45)*.96)),z=-1.62
    const point = new T.Vector3(x,y,z)
    cordPoints.push(point)
    if(j%2!==0 || Math.abs(x-.39)<.43) continue
    const bulb=new T.Mesh(new T.SphereGeometry(.035,12,8),bulbMat)
    bulb.position.set(x,y-.04,z);bulb.scale.y=1.24;night.add(bulb)
    lights.push(glow(x,y-.039,z+.05,j%6?0xff962a:0xffd247,.5))
  }
  night.add(new T.Mesh(new T.TubeGeometry(new T.CatmullRomCurve3(cordPoints),110,.006,5),cordMat))
  const shadeGlow=glow(.39,1.105,-.995,0xff8b2c,1.53)
  const stars=[]
  for(let i=0;i<135;i++){
    const x=-12+Math.sin(i*33.72)*5+10*(i%41)/40,y=-.8+Math.cos(i*45.875)*2.5
    stars.push(glow(x,y,-11.86,i%3?0x9af6ff:0xffd277,.055+.07*(i%5)/4))
  }
  const daySky=new T.Color(0xfffcf8), duskSky=new T.Color(0x879eff)
  const dayRim=new T.Color(0xffedc1), duskRim=new T.Color(0x50d6ff)
  const dayFill=new T.Color(0xd4efff),duskFill=new T.Color(0xa587ff)
  const daySun=new T.Color(0xffecd4),duskSun=new T.Color(0x84b6ff)
  return (t, mixAmount)=>{
    const a=mixAmount
    sun.intensity=mix(2.02,.43,a);sun.color.copy(daySun).lerp(duskSun,a)
    sky.intensity=mix(1.52,.32,a);sky.color.copy(daySky).lerp(duskSky,a)
    fill.intensity=mix(.64,.47,a);fill.color.copy(dayFill).lerp(duskFill,a)
    rim.intensity=mix(1.18,1.74,a);rim.color.copy(dayRim).lerp(duskRim,a)
    lamp.intensity=a*1.65;bounce.intensity=a*1.24;moon.intensity=a*.68;key.intensity=a*1.54
    night.visible=a>.005
    if(!night.visible)return
    bulbMat.opacity=a;cordMat.opacity=a;shadeGlow.opacity=.82*a
    lights.forEach((m,i)=>m.opacity=a*(.86+.135*Math.sin(t*2.8+i)))
    stars.forEach((m,i)=>m.opacity=a*(.63+.36*Math.cos(t*2.1+i*41.51)))
  }
}
