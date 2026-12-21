import * as T from 'three'
import { makeCafe } from './cafe.js'
import { makeCounter } from './counter.js'
import { makePip } from './pip.js'
import { makeGuest } from './guests.js'
import { makeTwilight } from './twilight.js'
import { makeAtmosphere } from './atmosphere.js'

export const anchors = {
  cup:[-.64,.425,.58], plate:[.80,.29,.65], spoon:[.05,.06,.84],
  plant:[-1.8,.94,.20], book:[1.85,.366,.38], pip:[.74,1.12,-.16],
}
const guestX = [-1.32,0,1.32]
const pi = Math.PI
export const clamp=(v,min,max)=>Math.min(max,Math.max(min,v))
export function makeWorld(canvas, pick) {
  const renderer = new T.WebGLRenderer({canvas,antialias:true,alpha:false,powerPreference:'high-performance',preserveDrawingBuffer:false})
  renderer.shadowMap.enabled = true
  renderer.shadowMap.type = T.PCFSoftShadowMap
  const scene = new T.Scene(), camera = new T.PerspectiveCamera(37,1,.025,55)
  scene.background=new T.Color(0xffdfa9)
  const sun = new T.DirectionalLight(0xffecd4,2.02)
  sun.position.set(-4,6,3)
  sun.castShadow=true
  Object.assign(sun.shadow.camera,{left:-4,right:4,top:4,bottom:-4,near:.5,far:16})
  sun.shadow.mapSize.set(2048,2048);sun.shadow.bias=-.00034;sun.shadow.normalBias=.006
  const fill=new T.DirectionalLight(0xd4efff,.64)
  fill.position.set(3,3,5)
  const rim=new T.DirectionalLight(0xffedc1,1.18)
  rim.position.set(-2,3,-4)
  const sky=new T.HemisphereLight(0xfffcf8,0xffcaa9,1.52)
  scene.add(sun,fill,rim,sky)
  const cafe=makeCafe(),table=makeCounter(),pip=makePip()
  pip.root.position.set(.74,0,-.16)
  scene.add(cafe,table,pip.root)
  const guests=guestX.map((x,i)=>{
    const g=makeGuest(i)
    g.root.position.set(x,0,-.16)
    scene.add(g.root)
    return g
  })

  // Sweep in physical coordinates across the actual 3D surfaces, including animated meshes.
  const sweep={value:-6}, scanning={value:0},night={value:0}
  const materials=new Set()
  scene.traverse(o=>{
    if (!o.isMesh) return
    for(const material of [o.material].flat()) materials.add(material)
  })
  for (const m of materials){
    m.onBeforeCompile=shader=>{
      Object.assign(shader.uniforms,{uSweep:sweep,uScanning:scanning,uDusk:night})
      shader.vertexShader='varying vec3 scanPos;\n'+shader.vertexShader.replace('#include <project_vertex>',
        '#include <project_vertex>\nscanPos=(modelMatrix * vec4(transformed,1.)).xyz;')
      shader.fragmentShader='varying vec3 scanPos; uniform float uSweep,uScanning,uDusk;\n'+shader.fragmentShader.replace('#include <opaque_fragment>',`
        if (uDusk>0.0 && scanPos.z< -2.4) {
          vec3 midnight=outgoingLight*vec3(.085,.125,.27);
          if(scanPos.z < -11.9) midnight=mix(vec3(.13,.053,.21),vec3(.004,.016,.084),smoothstep(-1.6,1.6,scanPos.y));
          else if(scanPos.z < -9.245 && outgoingLight.r>.52) midnight=vec3(.88,.955,1.);
          else if(scanPos.z > -6.4 && outgoingLight.r > .52 && outgoingLight.g>.23) midnight+=vec3(.018,.009,.035);
          outgoingLight=mix(outgoingLight,midnight,uDusk);
        }
        if (uScanning>0.0) {
          vec3 p=scanPos*8.;
          vec3 nn=abs(normalize(cross(dFdx(p),dFdy(p))));
          vec3 r=abs(fract(p-.5)-.5)/max(fwidth(p),vec3(.001));
          vec3 g=(1.-smoothstep(vec3(.35),vec3(1.15),r))*(1.-pow(nn,vec3(2.)));
          float dist=uSweep-scanPos.x-.16*scanPos.y+.08*scanPos.z;
          float beam=exp(-abs(dist)*8.);
          float grid=max(max(g.x,g.y),g.z);
          vec3 aqua=vec3(.10,1.,.8);
          vec3 echo=vec3(.009,.04,.074)+outgoingLight*vec3(.083,.20,.31)+aqua*grid*.50;
          outgoingLight=mix(outgoingLight*.60,echo,smoothstep(-.05,.05,dist))+aqua*beam*(.9+1.3*grid);
        }
        #include <opaque_fragment>`)
    }
  }
  const twilight=makeTwilight(scene,{sun,fill,rim,sky})
  const air=makeAtmosphere(scene)
  const rings=[]
  for(let i=0;i<3;i++){
    const ring=new T.Mesh(new T.TorusGeometry(.32,.007,10,100),new T.MeshBasicMaterial({color:0xbfffea,transparent:true,depthWrite:false}))
    scene.add(ring);rings.push(ring)
  }
  // Polished glass beads catch a directional rim without a full-screen transmission buffer.
  const beadGeometry=new T.SphereGeometry(.046,24,18)
  const beads=Object.entries(anchors).slice(0,5).map(([name,a])=>{
    const bead=new T.Mesh(beadGeometry,new T.ShaderMaterial({
      transparent:true,depthWrite:false,uniforms:{tint:{value:new T.Color(0x95ffde)}},
      vertexShader:'varying vec3 n; varying vec3 v;void main(){vec4 p=modelViewMatrix*vec4(position,1.);v=-p.xyz;n=normalMatrix*normal;gl_Position=projectionMatrix*p;}',
      fragmentShader:`varying vec3 n; varying vec3 v;uniform vec3 tint;void main(){
        vec3 d=normalize(n);
        float f=pow(1.-abs(dot(d,normalize(v))),.8);
        float l=pow(max(dot(d,normalize(vec3(-.3,.45,1.))),0.),80.);
        gl_FragColor=vec4(mix(tint,vec3(1.),f+l),.15+f+l);
        #include <colorspace_fragment>
      }`
    }))
    bead.position.set(...a);scene.add(bead);return bead
  })
  const cast=new T.Raycaster()
  let yaw=0,pitch=0,zoom=1,drag=0,oldx=0,oldy=0,pinch=0
  const pointers = new Map()
  function resize() {
    const w=innerWidth,h=innerHeight
    camera.aspect=w/h
    renderer.setPixelRatio(Math.min(devicePixelRatio,window.__portrait?2.5:2,2500/Math.max(w,h)))
    renderer.setSize(w,h,false)
  }
  resize();window.addEventListener('resize',resize)
  function hit(e){
    cast.setFromCamera({x:e.clientX/innerWidth*2-1,y:1-e.clientY/innerHeight*2},camera)
    const candidates=cast.intersectObjects([table,...(pip.root.visible ? [pip.root] : guests.map(g=>g.root))],true)
    for (const hit of candidates){
      for(let o=hit.object;o;o=o.parent){
        if (o===pip.root) return 'pip'
        const guest=guests.findIndex(g=>g.root===o)
        if(guest>=0)return 'guest'+guest
        if (Object.hasOwn(anchors,o.name))return o.name
      }
    }
  }
  function distance(){
    const [a,b]=pointers.values()
    return b?Math.hypot(b.clientX-a.clientX,b.clientY-a.clientY):0
  }
  canvas.onpointerdown=e=>{
    canvas.setPointerCapture(e.pointerId)
    pointers.set(e.pointerId,e);oldx=e.clientX;oldy=e.clientY;drag=0;pinch=distance()
  }
  canvas.onpointermove=e=>{
    if(!pointers.has(e.pointerId))return
    pointers.set(e.pointerId,e)
    let dx=e.clientX-oldx,dy=e.clientY-oldy
    if(pointers.size===2){
      let d=distance(); zoom=clamp(zoom*d/(pinch||d),.81,1.65);pinch=d;drag=20
    }else{
      drag+=Math.hypot(dx,dy)
      yaw=clamp(yaw-dx*.0035,-.43,.43)
      pitch=clamp(pitch+dy*.004,-.13,.43)
    }
    oldx=e.clientX;oldy=e.clientY
  }
  canvas.onpointerup=canvas.onpointercancel=e=>{
    pointers.delete(e.pointerId)
    if(drag<7 && e.type==='pointerup')pick(hit(e))
    if(pointers.size){const p=[...pointers.values()][0];oldx=p.clientX;oldy=p.clientY;drag=30}
  }
  canvas.onwheel=e=>{e.preventDefault();zoom=clamp(zoom*Math.exp(-e.deltaY*.0007),.81,1.65)}
  const project=(v)=>{
    const p=new T.Vector3(...v).project(camera)
    return {x:(p.x+1)*innerWidth*.5,y:(1-p.y)*innerHeight*.5}
  }
  function reset(){zoom=1;yaw=0;pitch=0}
  let lastT=0, pose=null
  function render(t,state) {
    const {mode,speaker,orbit,scan,selected}=state
    const people=mode==='people', scanMode=mode==='scan', tall=camera.aspect<.97
    const moving=orbit||0, angle=yaw+moving
    const distance=(tall?4.36:4.45)/(zoom*(state.dolly||1))
    const focusX=tall && !people ? (mode==='tutor'||mode==='quiz'?.58:(anchors[selected]?.[0]||0)*.53) : 0
    const focusY=tall&&mode==='tutor'?.16:.40
    const elev=.262+pitch+(scanMode?.075:0)
    const width=people?4.25:3.42
    camera.fov=Math.min(90,Math.max(32,2*Math.atan(Math.max(.90,Math.min(1.05,1.65/camera.aspect))*Math.tan(.325))*180/pi,2*Math.atan(width/(2*camera.aspect*4.36))*180/pi))
    const target=[focusX+Math.sin(angle)*distance*Math.cos(elev),focusY+distance*Math.sin(elev),distance*Math.cos(elev)*Math.cos(angle),focusX,focusY,camera.fov]
    const amount=state.inShow||state.reduce||!pose||t<lastT?1:1-Math.exp(-12*(t-lastT))
    lastT=t
    pose=target.map((v,i)=>amount===1?v:T.MathUtils.lerp(pose[i],v,amount))
    camera.position.set(...pose.slice(0,3));camera.fov=pose[5]
    camera.lookAt(pose[3],pose[4],0)
    camera.updateProjectionMatrix();camera.updateMatrixWorld()
    guests.forEach((g,i)=>{g.root.visible=people;if(people)g.animate(t,i===speaker,speaker)})
    pip.root.visible=!people
    pip.animate(t,mode==='tutor' && t-state.changed<2.0,mode==='quiz'&&state.feedback===true,
      !state.reduce&&(mode==='explore'||mode==='tutor') && t-state.greet<1.3?t-state.greet:false)
    night.value=state.dusk||0
    twilight(t,night.value)
    air(t,camera,mode,selected,night.value)
    scanning.value=scanMode?1:0
    sweep.value=scan*7.4-3.7
    beads.forEach((b,i)=>{b.visible=scanMode&&b.position.x<sweep.value;b.scale.setScalar(1.7+.25*Math.sin(t*3+i))})
    rings.forEach((ring,i)=>{
      ring.visible=people&&speaker>=0
      if(!ring.visible)return
      const phase=(t*.73+i/3)%1
      ring.position.set(guestX[speaker],.69,-.36)
      ring.scale.setScalar(1.25+phase*.78);ring.material.opacity=1-phase
    })
    renderer.render(scene,camera)
  }
  return {render,reset,project,guestX,rotate:(y,p,z)=>{yaw=y;pitch=p;zoom=z}}
}
