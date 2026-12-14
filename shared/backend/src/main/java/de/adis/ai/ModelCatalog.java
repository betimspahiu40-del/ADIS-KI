package de.adis.ai;

import java.util.List;
import java.util.Map;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.HexFormat;

/** Product profiles disclose their actual weights. An untrained architecture is never selectable as a model. */
final class ModelCatalog {
    static Map<String,Object> profiles(){return profiles(null);}
    static Map<String,Object> profiles(Path data){return Json.obj("profiles",List.of(
        adaptation(data),
        pilot(data),
        Json.obj("name","Stable Diffusion 1.5","kind","image","baseModel","stable-diffusion-v1-5/stable-diffusion-v1-5","ownWeights",false,"license","creativeml-openrail-m","availability","check-generation-status"),
        Json.obj("name","Zeroscope 576w","kind","video","baseModel","cerspense/zeroscope_v2_576w","ownWeights",false,"license","cc-by-nc-4.0","audioComposition",List.of("AudioLDM ambient sound","Piper German narration","FFmpeg mux"),"availability","check-generation-status"),
        Json.obj("name","Adis-AI1","kind","training-target-image","ownWeights",false,"trained",false,"selectable",false,"state","requires-training-hardware-and-data"),
        Json.obj("name","AdisVEO Gen 1","kind","training-target-video","ownWeights",false,"trained",false,"selectable",false,"state","requires-training-hardware-and-data")
    ));}
    private static Map<String,Object> adaptation(Path data){
        var profile=Json.obj("name","Adis20-8B OSS","model",LocalAdisModel.ID,"kind","qwen-adaptation","baseModel","Qwen/Qwen3-VL-8B-Instruct","license","Apache-2.0","fromScratch",false,"ownWeights",false,"ownAdapter",false,"trained",false,"selectable",false,"parameters",8818470640L,"state","no-verified-local-adaptation","pipeline","models/adis20_8b/finetune","qualityComparedToChatGPT","not-evaluated");
        if(data==null)return profile;
        try{var provider=LocalAdisModel.forProject(data.toAbsolutePath().normalize().getParent());var checked=provider.artifacts();var report=Json.map(checked.get("training"));profile.put("trained",true);profile.put("ownAdapter",true);profile.put("selectable",true);profile.put("state","trained-and-locally-verified-qwen-adaptation");for(String key:List.of("optimizerSteps","trainableParameters","adapterSha256","baselineEvalLoss","afterEvalLoss","baselineCorrect","afterCorrect","generationCases","domainQualityGatePassed","generalQualityProven"))if(report.containsKey(key))profile.put(key,report.get(key));}
        catch(Exception unavailable){/* No successful training or native validation is invented. */}
        return profile;
    }
    private static Map<String,Object> pilot(Path data){
        var profile=Json.obj("name","Adis20-Pilot-0.5B","kind","training-pilot","baseModel","HuggingFaceTB/SmolVLM-500M-Instruct","ownWeights",false,"ownAdapter",false,"trained",false,"pilotOnly",true,"selectable",false,"state","no-verified-local-adapter","purpose","small-adapter-training-proof-only");
        if(data==null)return profile;
        try{
            Path root=data.toAbsolutePath().normalize().getParent().resolve("models/adis20");Path manifest=root.resolve("artifacts/pilot-20261119-manifest.json");
            if(!Files.isRegularFile(manifest,LinkOption.NOFOLLOW_LINKS)||Files.size(manifest)>65536)return profile;
            var report=Json.map(Json.read(Files.readString(manifest)));
            if(!Json.bool(report,"trained",false)||!Json.bool(report,"ownAdapter",false)||!Json.bool(report,"pilotOnly",false)||Json.bool(report,"newFullWeightsTrained",true)||!profile.get("baseModel").equals(report.get("baseModel")))return profile;
            Path relative=Path.of(Json.str(report,"checkpointPath",""));Path checkpoint=root.resolve(relative).normalize();if(relative.isAbsolute()||!checkpoint.startsWith(root)||checkpoint.equals(root))return profile;
            Path weights=checkpoint.resolve("adapter_model.safetensors");if(!Files.isRegularFile(weights,LinkOption.NOFOLLOW_LINKS)||Files.size(weights)>32*1024*1024)return profile;
            String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(weights)));
            if(!hash.equals(report.get("adapterSha256")))return profile;
            profile.put("trained",true);profile.put("ownAdapter",true);profile.put("state","trained-pilot-adapter");
            for(String key:List.of("optimizerSteps","trainableParameters","trainLoss","heldOutLoss","generationEvaluation","runtimeCompatibility","limitations","adapterSha256"))if(report.containsKey(key))profile.put(key,report.get(key));
        }catch(Exception ignored){/* An absent or altered local artifact never proves training. */}
        return profile;
    }
}
