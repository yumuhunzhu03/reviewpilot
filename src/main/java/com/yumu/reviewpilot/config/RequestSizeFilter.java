package com.yumu.reviewpilot.config;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.*;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
@Component
@Order(org.springframework.core.Ordered.HIGHEST_PRECEDENCE+2)
public class RequestSizeFilter extends OncePerRequestFilter{
 static final int MAX=6_000_000;
 @Override protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain)throws IOException,ServletException{
  if(!"POST".equals(req.getMethod())||!req.getRequestURI().startsWith(req.getContextPath()+"/api/")){chain.doFilter(req,res);return;}
  if(req.getContentLengthLong()>MAX){deny(res);return;}
  byte[] data=req.getInputStream().readNBytes(MAX+1);
  if(data.length>MAX){deny(res);return;}
  HttpServletRequest wrapped=new HttpServletRequestWrapper(req){
   @Override public ServletInputStream getInputStream(){
    ByteArrayInputStream in=new ByteArrayInputStream(data);
    return new ServletInputStream(){
     public int read(){return in.read();}
     public int read(byte[] b,int o,int l){return in.read(b,o,l);}
     public boolean isFinished(){return in.available()==0;}
     public boolean isReady(){return true;}
     public void setReadListener(ReadListener l){throw new UnsupportedOperationException("Blocking MVC only");}
    };
   }
   @Override public BufferedReader getReader(){return new BufferedReader(new InputStreamReader(getInputStream(),java.nio.charset.StandardCharsets.UTF_8));}
  };
  chain.doFilter(wrapped,res);
 }
 private static void deny(HttpServletResponse res)throws IOException{res.setStatus(413);res.setContentType("application/json");res.getWriter().write("{\"error\":\"Request too large\"}");}
}
