package com.yumu.reviewpilot.github;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.Flow.Subscription;
final class BoundedBodySubscriber implements HttpResponse.BodySubscriber<String>{
 private final int limit;private final long timeoutMs;
 private static final ScheduledExecutorService TIMER=Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"bounded-http-deadline");t.setDaemon(true);return t;});private int size;private Subscription subscription;
 private final java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream();
 private final CompletableFuture<String> result=new CompletableFuture<>();
 BoundedBodySubscriber(int limit){this(limit,30_000);}
 BoundedBodySubscriber(int limit,long timeoutMs){this.limit=limit;this.timeoutMs=timeoutMs;}
 public CompletionStage<String> getBody(){return result;}
 public void onSubscribe(Subscription s){subscription=s;var timer=TIMER.schedule(()->{if(result.completeExceptionally(new java.io.IOException("Response body deadline exceeded")))s.cancel();},timeoutMs,TimeUnit.MILLISECONDS);result.whenComplete((v,e)->timer.cancel(false));s.request(1);}
 public void onNext(List<ByteBuffer> chunks){
  for(ByteBuffer chunk:chunks){
   int count=chunk.remaining();
   if(count>limit-size){subscription.cancel();result.completeExceptionally(new java.io.IOException("Response exceeds configured size limit"));return;}
   byte[] b=new byte[count];chunk.get(b);out.writeBytes(b);size+=count;
  }
  subscription.request(1);
 }
 public void onError(Throwable e){result.completeExceptionally(e);}
 public void onComplete(){result.complete(out.toString(java.nio.charset.StandardCharsets.UTF_8));}
}
