window.applyState=(root,s,THREE)=>{
  const meshes=[];root.traverse(o=>{if(o.isMesh)meshes.push(o)});
  const dark=new THREE.MeshStandardMaterial({color:0x1d1e21,roughness:0.9,side:THREE.BackSide});
  const DOOR={gray:0xc9cbcd,green:0x2f3a39,black:0x2b2c30}[s.trim||'gray'];
  const trim=new THREE.MeshStandardMaterial({color:0x4a4c52,roughness:0.8,side:THREE.DoubleSide});
  const doorTrim=new THREE.MeshStandardMaterial({color:DOOR,roughness:0.75,side:THREE.DoubleSide});
  const nm=m=>m.name+'|'+(m.parent?m.parent.name:'');
  for(const m of meshes){
    if(nm(m).startsWith('int_')||nm(m).includes('|int_')){continue;}
    if(nm(m).includes('handlewall')){m.material=m.material.clone();m.material.side=THREE.DoubleSide;continue;}
    if(nm(m).includes('light_head')){m.material=m.material.clone();m.material.emissive=new THREE.Color(0xffffff);m.material.emissiveIntensity=s.lights?4:0.08;continue;}
    if(nm(m).includes('tailgate_light')){m.material=m.material.clone();m.material.emissive=new THREE.Color(0xff2020);m.material.emissiveMap=m.material.map;m.material.emissiveIntensity=s.lights?9:0;}
    if(nm(m).includes('_in__'))m.material=nm(m).includes('door_')?doorTrim:trim;else m.material.side=THREE.FrontSide;const b=new THREE.Mesh(m.geometry,dark);m.add(b);}
  root.updateMatrixWorld(true);
  const pick=p=>meshes.filter(m=>m.name.startsWith(p)||(m.parent&&m.parent.name.startsWith(p)));
  const pivot=(x,y,z)=>{const p=new THREE.Object3D();p.position.set(x,y,z);root.add(p);p.updateMatrixWorld(true);return p;};
  const D=THREE.MathUtils.degToRad;
  const win=s.windows||[], doors=s.doors||[];
  // flush handles (Ioniq 5): pivot 20% in from the front end (front tip dips in), the rear end swings out ~22 deg and opens a black pocket
  for(const m of meshes){
    if(nm(m).includes('_pocket')){m.material=new THREE.MeshStandardMaterial({color:0x08090a,roughness:0.9,side:THREE.DoubleSide});}
    else if(nm(m).includes('_handle')&&!nm(m).includes('handlewall')){m.material=m.material.clone();m.material.polygonOffset=true;m.material.polygonOffsetFactor=-2;m.material.polygonOffsetUnits=-8;}
  }
  if(s.unlocked){
    for(const id of ['FL','FR','RL','RR']){
      const hs=pick('door_'+id+'_handle'); const dec=hs.find(m=>!nm(m).includes('handlewall'));
      if(!dec)continue;
      const g=dec.geometry, pa=g.attributes.position, na=g.attributes.normal; const n=new THREE.Vector3();
      for(let i=0;i<na.count;i++)n.add(new THREE.Vector3().fromBufferAttribute(na,i));
      n.normalize().transformDirection(dec.matrixWorld);
      let front=null, rear=null;
      for(let i=0;i<pa.count;i++){const p=new THREE.Vector3().fromBufferAttribute(pa,i).applyMatrix4(dec.matrixWorld);
        if(!front||p.z>front.z)front=p; if(!rear||p.z<rear.z)rear=p;}
      const axis=new THREE.Vector3(0,1,0).sub(n.clone().multiplyScalar(n.y)).normalize();
      const pp=front.clone().lerp(rear,0.20); const piv=pivot(pp.x,pp.y,pp.z);
      let ang=D(22); const test=rear.clone().sub(front).applyAxisAngle(axis,ang);
      if(test.dot(n)<0) ang=-ang;
      for(const m of hs) piv.attach(m);
      piv.quaternion.setFromAxisAngle(axis,ang);
      root.updateMatrixWorld(true);
      for(const m of hs) root.attach(m);
    }
    root.updateMatrixWorld(true);
  }
  // windows: shrink glass down toward the belt line
  for(const w of ['FL','FR','RL','RR']) if(win.includes(w)) for(const m of pick('win_'+w)){
    const p=pivot(0,1.17,0);p.attach(m);p.scale.y=0.12;}
  root.updateMatrixWorld(true);
  const door=(id,z,ang)=>{const L=id[1]==='L';const p=pivot(L?0.92:-0.92,0.8,z);
    for(const m of [...pick('door_'+id),...pick('win_'+id)]) p.attach(m);
    if(doors.includes(id)) p.rotation.y=D(L?-ang:ang);};
  door('FL',1.27,62);door('FR',1.27,62);door('RL',0.01,66);door('RR',0.01,66);
  {const p=pivot(0,1.10,1.20);for(const m of pick('hood'))p.attach(m);if(s.hood)p.rotation.x=D(-45);}
  {const p=pivot(0,1.555,-1.02);for(const m of pick('tailgate'))p.attach(m);if(s.tailgate)p.rotation.x=D(62);}
};
