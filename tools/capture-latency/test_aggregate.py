# SPDX-License-Identifier: GPL-3.0-or-later
"""Owner-entered ordinary neutral timing summaries, no SDK or media."""
import contextlib
import hashlib
import io
import json
from pathlib import Path
import unittest
import aggregate

class AggregateTest(unittest.TestCase):
    def test_exact_single_shot_binding(self):
        path=Path(__file__).with_name("measure.py")
        data=path.read_bytes()
        blob=hashlib.sha1(f"blob {len(data)}\0".encode()+data).hexdigest()
        self.assertEqual(blob,"c739f23bba5967c26d08a2f3327148fae3af3f9f")
    def test_nearest_rank_and_distinct_endpoint_orders(self):
        control=[]
        candidate=[]
        for i in range(1,21):
            origin=1_000_000*i
            control.append((origin,origin+10,origin+20,origin+100*i,origin+100*i+50))
            # Here provider return precedes app-ready. No sorting/pairing by absolute clock.
            candidate.append((-origin,-origin+10,-origin+20,-origin+80*i+90,-origin+80*i))
        result=aggregate.compare(control,candidate,2,1)
        self.assertEqual(result["control"]["counts"],{"included":20,"inconclusive":2,"attempted":22})
        self.assertEqual(result["candidate"]["counts"],{"included":20,"inconclusive":1,"attempted":21})
        control_endpoints=result["control"]["endpoints"]
        candidate_endpoints=result["candidate"]["endpoints"]
        self.assertEqual(control_endpoints["app_shutter_ready_us"],{"p50":1000,"p95":1900})
        self.assertEqual(control_endpoints["scoped_publish_update_return_us"],{"p50":1050,"p95":1950})
        self.assertEqual(candidate_endpoints["app_shutter_ready_us"],{"p50":890,"p95":1610})
        self.assertEqual(candidate_endpoints["scoped_publish_update_return_us"],{"p50":800,"p95":1520})
        self.assertEqual(result["candidate_minus_control_us"]["app_shutter_ready_us"],
                         {"p50":-110,"p95":-290})
        self.assertEqual(result["candidate_minus_control_us"]["scoped_publish_update_return_us"],
                         {"p50":-250,"p95":-430})
    def test_small_unequal_and_inconclusive_groups(self):
        a=[(100,110,120,160,150),(200,210,220,280,290)]
        b=[(500,510,520,560,550)]
        r=aggregate.compare(a,b,1,3)
        self.assertEqual(r["control"]["counts"]["attempted"],3)
        self.assertEqual(r["candidate"]["counts"]["attempted"],4)
        self.assertEqual(r["control"]["endpoints"]["app_shutter_ready_us"],{"p50":60,"p95":None})
        self.assertEqual(r["candidate_minus_control_us"]["app_shutter_ready_us"],{"p50":0,"p95":None})
        empty=aggregate.compare([],b,3,0)
        self.assertEqual(empty["control"]["counts"],{"included":0,"inconclusive":3,"attempted":3})
        self.assertEqual(empty["control"]["endpoints"]["app_shutter_ready_us"],{"p50":None,"p95":None})
        self.assertEqual(empty["candidate_minus_control_us"]["app_shutter_ready_us"],{"p50":None,"p95":None})
    def test_owner_numeric_cli(self):
        args=["--confirm-owner-isolation","--control-inconclusive","1","--candidate-inconclusive","0",
              "--control-shot","100","110","120","180","170",
              "--control-shot","200","210","220","290","300",
              "--candidate-shot","400","410","420","480","475"]
        with contextlib.redirect_stdout(io.StringIO()) as out:
            self.assertEqual(aggregate.main(args),0)
        result=json.loads(out.getvalue())
        self.assertEqual(result["control"]["counts"]["included"],2)
        self.assertEqual(result["candidate"]["counts"]["included"],1)
        self.assertEqual(result["candidate"]["endpoints"]["scoped_publish_update_return_us"]["p50"],75)
        self.assertIsNone(result["candidate_minus_control_us"]["scoped_publish_update_return_us"]["p95"])

if __name__=="__main__":
    unittest.main()
