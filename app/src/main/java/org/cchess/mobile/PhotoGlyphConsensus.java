package org.cchess.mobile;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;

/** Compare red glyphs printed on white discs in a perspective-rectified photo. */
final class PhotoGlyphConsensus {
    private static final int STEP = 80, PAD = 64, PATCH = 2 * PAD + 1;
    private static final int SIZE = 48, MID = SIZE / 2, RADIUS = 20;
    private static final int[] BLUR = {1, 14, 62, 102, 62, 14, 1};

    private PhotoGlyphConsensus() {}

    static int referencePawns(char[] symbols) {
        int pawns = 0;
        for (char c : symbols) if (c == 'P') pawns++;
        // We need two references and space for at least one more pawn.
        return pawns >= 2 && pawns < 5 ? pawns : 0;
    }

    static BitSet correct(int[] rgb, int width, int height, char[] symbols) {
        BitSet changed = new BitSet(90);
        if (width != 800 || height != 880 || rgb == null || rgb.length != width * height
                || symbols == null || symbols.length != 90) return changed;
        int pawns = referencePawns(symbols);
        if (pawns == 0) return changed;
        List<Glyph> glyphs = new ArrayList<>();
        for (int i = 0; i < symbols.length; i++) {
            if ("KABNRCPEH".indexOf(symbols[i]) < 0) continue;
            int x = ((i % 9) + 1) * STEP, y = ((i / 9) + 1) * STEP;
            Ring rim = findRing(rgb,width,x,y);
            if (rim == null) continue;
            float[] face = normalize(rgb,width,x-PAD,y-PAD,rim);
            if (face != null) glyphs.add(new Glyph(i, symbols[i], face));
        }
        int references = 0;
        for (Glyph g : glyphs) if (g.symbol == 'P') references++;
        if (references < 2) return changed;
        for (Glyph g : glyphs) {
            if (g.symbol == 'K' || g.symbol == 'P') continue;
            double best = 0, second = 0, rival = 0;
            for (Glyph other : glyphs) {
                if (other.symbol != 'P') continue;
                double s = correlation(g,other);
                if (s > best) { second = best; best = s; }
                else second = Math.max(second,s);
            }
            if (best < .92 || second < .90) continue;
            for (Glyph other : glyphs) {
                if (g == other || other.symbol == 'P') continue;
                rival = Math.max(rival,correlation(g,other));
                if (best-rival < .10) break;
            }
            if (best-rival >= .10) changed.set(g.index);
        }
        if (pawns + changed.cardinality() > 5) changed.clear();
        for (int i=changed.nextSetBit(0); i>=0; i=changed.nextSetBit(i+1)) symbols[i]='P';
        return changed;
    }

    private static final class Ring {
        double x,y,ux,uy,vx,vy,cost;
    }

    private static double excess(int r,int g,int b) {
        // Subtract yellow/brown wood from red ink. Dark red and magenta both survive.
        return r-g-.75*(g-b);
    }

    private static Ring findRing(int[] rgb,int width,int x,int y) {
        int side = PATCH, area = side*side;
        byte[] mask = new byte[area];
        for (int j=0;j<side;j++) {
            int start=(y-PAD+j)*width+x-PAD;
            for (int i=0;i<side;i++) {
                int color=rgb[start+i], r=(color>>16)&255, g=(color>>8)&255, b=color&255;
                mask[j*side+i]=(byte)(excess(r,g,b)>14 && r-g>11 ? 1:0);
            }
        }
        // Both the ink outline and the enclosed light face trace the printed rim.
        int[] queue=new int[area], left=new int[side], right=new int[side];
        Ring best=null;
        for (int start=0;start<area;start++) {
            if (mask[start]<0) continue;
            byte value=mask[start];
            int count=1, idx=0, minY=side, maxY=-1, minX=side, maxX=-1;
            boolean outer=false;
            Arrays.fill(left,side);
            Arrays.fill(right,-1);
            mask[start]=-1; queue[0]=start;
            while (idx<count) {
                int pos=queue[idx++], yy=pos/side, xx=pos%side;
                if (xx==0 || yy==0 || xx==side-1 || yy==side-1) outer=true;
                minY=Math.min(minY,yy); maxY=Math.max(maxY,yy);
                minX=Math.min(minX,xx); maxX=Math.max(maxX,xx);
                left[yy]=Math.min(left[yy],xx); right[yy]=Math.max(right[yy],xx);
                for (int dy=-1;dy<=1;dy++) {
                    int ny=yy+dy;
                    if (ny<0 || ny==side) continue;
                    for (int dx=-1;dx<=1;dx++) {
                        if (dx==0 && dy==0 || value==0 && dx!=0 && dy!=0) continue;
                        int nx=xx+dx;
                        if (nx<0 || nx==side) continue;
                        int n=ny*side+nx;
                        if (mask[n]==value) {mask[n]=-1; queue[count++]=n;}
                    }
                }
            }
            int boxWidth=maxX-minX+1, boxHeight=maxY-minY+1;
            if (outer || count<42 || boxWidth<27 || boxHeight<27 || boxWidth>83 || boxHeight>83) continue;
            Ring ring=fitFilledShape(left,right,minY,maxY);
            if (ring!=null && (best==null || ring.cost<best.cost)) best=ring;
        }
        return best;
    }

    private static Ring fitFilledShape(int[] left,int[] right,int top,int bottom) {
        double n=0,x=0,y=0,xx=0,yy=0,xy=0;
        for (int i=top;i<=bottom;i++) {
            int a=left[i], b=right[i], width=b-a+1;
            if (width<=0) continue;
            // Fill to the rim to remove differences between text inside the face.
            double sx=.5*width*(a+b);
            n+=width; x+=sx; y+=width*i; xy+=sx*i; yy+=(double)width*i*i;
            xx+=(double)b*(b+1)*(2*b+1)/6. - (double)(a-1)*a*(2*a-1)/6.;
        }
        if (n<.08*STEP*STEP || n>.80*STEP*STEP) return null;
        x/=n; y/=n;
        xx=xx/n-x*x; yy=yy/n-y*y; xy=xy/n-x*y;
        double diff=Math.hypot(xx-yy,2*xy);
        double major=2*Math.sqrt(Math.max(0,(xx+yy+diff)*.5));
        double minor=2*Math.sqrt(Math.max(0,(xx+yy-diff)*.5));
        if (minor<.175*STEP || major>.51*STEP || minor<.69*major) return null;
        double fill=n/(Math.PI*major*minor), dist=Math.hypot(x-PATCH*.5,y-PATCH*.5);
        if (fill<.87 || fill>1.13 || dist>.47*STEP) return null;
        double ang=.5*Math.atan2(2*xy,xx-yy), cos=Math.cos(ang), sin=Math.sin(ang);
        Ring out=new Ring();
        out.x=x; out.y=y; out.ux=major*cos; out.uy=major*sin;
        out.vx=-minor*sin; out.vy=minor*cos; out.cost=dist-.34*(major+minor);
        return out;
    }

    private static float[] normalize(int[] rgb,int width,int left,int top,Ring rim) {
        int num=SIZE*SIZE, count=0;
        float[] ink=new float[num], sorted=new float[num];
        int[][] colorHist=new int[3][256];
        for (int y=0;y<SIZE;y++) for (int x=0;x<SIZE;x++) {
            double u=(x-MID)/(double)RADIUS, v=(y-MID)/(double)RADIUS;
            if (u*u+v*v >= .79*.79) continue;
            double px=left+rim.x+rim.ux*u+rim.vx*v, py=top+rim.y+rim.uy*u+rim.vy*v;
            int ix=(int)px, iy=(int)py; double fx=px-ix, fy=py-iy;
            int p00=rgb[iy*width+ix],p01=rgb[iy*width+ix+1];
            int p10=rgb[(iy+1)*width+ix],p11=rgb[(iy+1)*width+ix+1];
            int r=interpolate(p00,p01,p10,p11,16,fx,fy), g=interpolate(p00,p01,p10,p11,8,fx,fy);
            int b=interpolate(p00,p01,p10,p11,0,fx,fy);
            colorHist[0][r]++;colorHist[1][g]++;colorHist[2][b]++;
            sorted[count++]=ink[y*SIZE+x]=(float)excess(r,g,b);
        }
        int lo=255,hi=0;
        for (int[] hist:colorHist) {
            int sum=0, i=0; while (i<255 && (sum+=hist[i])<count/2) i++;
            lo=Math.min(lo,i);hi=Math.max(hi,i);
        }
        if (lo<97 || hi-lo>55) return null;
        Arrays.sort(sorted,0,count);
        double low=sorted[(int)(.35*(count-1))], high=sorted[(int)(.96*(count-1))];
        if (high-low<34) return null;
        double threshold=low+.38*(high-low);
        int active=0;
        for (int y=0;y<SIZE;y++) for (int x=0;x<SIZE;x++) {
            int i=y*SIZE+x, dx=x-MID,dy=y-MID;
            ink[i]=dx*dx+dy*dy<.79*.79*RADIUS*RADIUS && ink[i]>threshold?1:0;
            if (ink[i]!=0) active++;
        }
        if (active<.08*count || active>.64*count) return null;
        float[] temp=new float[num];
        for (int y=3;y<SIZE-3;y++) for (int x=3;x<SIZE-3;x++)
            for (int k=-3;k<=3;k++) temp[y*SIZE+x]+=ink[y*SIZE+x+k]*BLUR[k+3]/256f;
        Arrays.fill(ink,0f);
        for (int y=3;y<SIZE-3;y++) for (int x=3;x<SIZE-3;x++)
            for (int k=-3;k<=3;k++) ink[y*SIZE+x]+=temp[(y+k)*SIZE+x]*BLUR[k+3]/256f;
        return ink;
    }

    private static int interpolate(int a,int b,int c,int d,int shift,double fx,double fy) {
        return (int)Math.round((1-fy)*((1-fx)*((a>>shift)&255)+fx*((b>>shift)&255))
                +fy*((1-fx)*((c>>shift)&255)+fx*((d>>shift)&255)));
    }

    private static final class Glyph {
        final int index;
        final char symbol;
        final float[] base;
        final float[][] rotated=new float[60][];
        Glyph(int index,char symbol,float[] face) {
            this.index=index; this.symbol=symbol;
            base=unit(face); rotated[0]=base;
        }
        float[] rotated(int i) {
            if (rotated[i]!=null) return rotated[i];
            double a=Math.toRadians(6*i),cos=Math.cos(a),sin=Math.sin(a);
            float[] rotatedFace=new float[SIZE*SIZE];
            for (int y=4;y<SIZE-4;y++) for (int x=4;x<SIZE-4;x++) {
                int dx=x-MID,dy=y-MID;
                if (dx*dx+dy*dy>20*20) continue;
                double u=MID+cos*dx-sin*dy,v=MID+sin*dx+cos*dy;
                int ix=(int)u,iy=(int)v;
                double fx=u-ix,fy=v-iy;
                int j=iy*SIZE+ix;
                rotatedFace[y*SIZE+x]=(float)((1-fy)*((1-fx)*base[j]+fx*base[j+1])
                        +fy*((1-fx)*base[j+SIZE]+fx*base[j+SIZE+1]));
            }
            return rotated[i]=unit(rotatedFace);
        }
    }
    private static float[] unit(float[] values) {
        double sum=0; for (float v:values) sum+=v*v;
        float scale=(float)(1/Math.sqrt(Math.max(1e-9,sum)));
        for (int i=0;i<values.length;i++) values[i]*=scale;
        return values;
    }
    private static double correlation(Glyph a,Glyph b) {
        double best=0;
        for (int angle=0;angle<60;angle++) {
            float[] v=b.rotated(angle); double score=0;
            for (int i=0;i<v.length;i++) score+=a.base[i]*v[i];
            best=Math.max(best,score);
        }
        return best;
    }
}
